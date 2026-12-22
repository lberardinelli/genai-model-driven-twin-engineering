// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;

/**
 * Canonical form of the twins of a model with catalogue and the signature of a plant (spec.md A-6, research.md
 * R-6, data-model.md §1.2).
 *
 * <p>The rules give a twin provisional names and IDs ({@code twin-<n>}, research.md R-3). Before a
 * candidate is translated, scored or written, {@link #canonicalize(Resource)} runs on a copy of it:
 * twins are renamed, in document order, {@code "<origin name> <n>"} with {@code n ≥ 2} the first
 * number not used by an input resource or an earlier twin; the origin is the input resource whose
 * {@code ID} is the twin's {@value CatalogueModels#MARKER} value. A twin's {@code ID} becomes
 * {@code "IE_<name with spaces as _>"} and its interface IDs {@code "<name with spaces as _>.<interface
 * name>"} ({@code .FlowIn}, {@code .FlowOut}, {@code .Exec}). Every link touching a twin gets the
 * public naming ({@code "A->B"} for a layout link, {@code "<step>-<resource>"} for a step link) and
 * its sides are rewritten to the new IDs. Input resources and links touching no twin are untouched.
 *
 * <p>{@link #signature(Resource)} is the identity of a plant: the evaluation cache (R-11) and "the
 * same plant is written once" (FR-028) compare it.
 */
public final class Canonicalizer {

    private static final String FLOW_IN = "FlowIn";
    private static final String FLOW_OUT = "FlowOut";
    private static final String EXEC = "Exec";

    private Canonicalizer() {
    }

    /**
     * Gives every twin of {@code model} its canonical name and IDs and renames the links touching
     * a twin, in place (call it on a copy of the search graph).
     *
     * @return the renamings, provisional twin name → canonical name, in document order
     * @throws IllegalArgumentException naming the twin, if a twin's marker names no input resource
     */
    public static Map<String, String> canonicalize(Resource model) {
        List<EObject> resources = CatalogueModels.resources(model);
        Map<String, EObject> inputsById = new HashMap<>();
        Set<String> usedNames = new HashSet<>();
        List<EObject> twins = new ArrayList<>();
        for (EObject r : resources) {
            if (CatalogueModels.isTwin(r)) {
                twins.add(r);
            } else {
                inputsById.put(id(r), r);
                usedNames.add(CatalogueModels.name(r));
            }
        }

        // The origin of every twin, checked before anything is changed.
        Map<EObject, EObject> origins = new LinkedHashMap<>();
        for (EObject twin : twins) {
            String originId = string(CatalogueModels.attribute(twin, CatalogueModels.MARKER), "value");
            originId = originId == null ? "" : originId.strip();
            EObject origin = inputsById.get(originId);
            if (origin == null) {
                throw new IllegalArgumentException("twin '" + CatalogueModels.name(twin) + "': attribute '" + CatalogueModels.MARKER
                        + "' names '" + originId + "', which is no input resource");
            }
            origins.put(twin, origin);
        }

        // IDs held by elements that are not twins (and their interfaces): a twin must not take one,
        // even when its name differs (an input named "Crane_2" and a twin "Crane 2" share the token).
        Set<String> reservedIds = new HashSet<>();
        Set<EObject> twinSet = new HashSet<>(twins);
        for (EObject e : hierarchyContents(model)) {
            if (e.eClass().getName().equals("InternalElement") && !twinSet.contains(e)) {
                reservedIds.add(id(e));
                for (EObject iface : CatalogueModels.list(e, "externalInterface")) {
                    reservedIds.add(id(iface));
                }
            }
        }

        // Pass 1: names and IDs of the twins; old interface ID -> new interface ID.
        Map<String, String> renamings = new LinkedHashMap<>();
        Map<String, String> newIds = new HashMap<>();
        for (EObject twin : twins) {
            String base = CatalogueModels.name(origins.get(twin));
            int n = 2;
            while (usedNames.contains(base + " " + n) || clashes(twin, (base + " " + n).replace(' ', '_'), reservedIds)) {
                n++;
            }
            String name = base + " " + n;
            usedNames.add(name);
            String token = name.replace(' ', '_');
            reservedIds.add("IE_" + token);
            renamings.put(CatalogueModels.name(twin), name);
            CatalogueModels.set(twin, "name", name);
            CatalogueModels.set(twin, "iD", "IE_" + token);
            for (EObject iface : CatalogueModels.list(twin, "externalInterface")) {
                String newId = token + "." + CatalogueModels.name(iface);
                String oldId = id(iface);
                if (oldId != null) {
                    newIds.put(oldId, newId);
                }
                CatalogueModels.set(iface, "iD", newId);
                reservedIds.add(newId);
            }
        }
        if (newIds.isEmpty()) {
            return renamings;
        }

        // Pass 2: links touching a twin. The old IDs are unique in the model, so one simultaneous
        // mapping is right even when a new ID equals the old ID of a later twin.
        Map<String, EObject> interfaces = interfacesById(model);
        for (EObject link : links(model)) {
            String a = string(link, "refPartnerSideA");
            String b = string(link, "refPartnerSideB");
            if (!newIds.containsKey(a) && !newIds.containsKey(b)) {
                continue;
            }
            a = newIds.getOrDefault(a, a);
            b = newIds.getOrDefault(b, b);
            CatalogueModels.set(link, "refPartnerSideA", a);
            CatalogueModels.set(link, "refPartnerSideB", b);
            String name = publicLinkName(interfaces.get(a), interfaces.get(b));
            if (name != null) {
                CatalogueModels.set(link, "name", name);
            }
        }
        return renamings;
    }

    /**
     * The canonical text of a plant (R-6), one line per fact, each group sorted:
     * {@code resource <name> : <class>} for every resource, {@code step <step> -> <resource>} for
     * every step link, {@code layout <A> -> <B>} for every layout link. The model may be bound or
     * not; it should be canonical ({@link #canonicalize(Resource)}), else provisional names enter the
     * signature. The model is not changed.
     */
    public static String signature(Resource model) {
        List<EObject> resources = CatalogueModels.resources(model);
        Set<EObject> resourceSet = new HashSet<>(resources);
        Set<EObject> stepSet = new HashSet<>(CatalogueModels.steps(model));
        List<String> resourceLines = new ArrayList<>();
        for (EObject r : resources) {
            resourceLines.add("resource " + CatalogueModels.name(r) + " : " + className(r));
        }
        List<String> stepLines = new ArrayList<>();
        List<String> layoutLines = new ArrayList<>();
        Map<String, EObject> interfaces = interfacesById(model);
        for (EObject link : links(model)) {
            EObject a = interfaces.get(string(link, "refPartnerSideA"));
            EObject b = interfaces.get(string(link, "refPartnerSideB"));
            if (a == null || b == null) {
                continue;
            }
            EObject ownerA = a.eContainer();
            EObject ownerB = b.eContainer();
            if (stepSet.contains(ownerA) && resourceSet.contains(ownerB) && EXEC.equals(CatalogueModels.name(b))) {
                stepLines.add("step " + CatalogueModels.name(ownerA) + " -> " + CatalogueModels.name(ownerB));
            } else if (resourceSet.contains(ownerA) && resourceSet.contains(ownerB)
                    && FLOW_OUT.equals(CatalogueModels.name(a)) && FLOW_IN.equals(CatalogueModels.name(b))) {
                layoutLines.add("layout " + CatalogueModels.name(ownerA) + " -> " + CatalogueModels.name(ownerB));
            }
        }
        resourceLines.sort(null);
        stepLines.sort(null);
        layoutLines.sort(null);
        List<String> all = new ArrayList<>(resourceLines);
        all.addAll(stepLines);
        all.addAll(layoutLines);
        return String.join("\n", all);
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** Whether the ID or an interface ID {@code twin} would get from {@code token} is already held. */
    private static boolean clashes(EObject twin, String token, Set<String> reservedIds) {
        if (reservedIds.contains("IE_" + token)) {
            return true;
        }
        for (EObject iface : CatalogueModels.list(twin, "externalInterface")) {
            if (reservedIds.contains(token + "." + CatalogueModels.name(iface))) {
                return true;
            }
        }
        return false;
    }

    /** {@code "A->B"} for a layout link, {@code "<step>-<resource>"} for a step link, else null. */
    private static String publicLinkName(EObject a, EObject b) {
        if (a == null || b == null || a.eContainer() == null || b.eContainer() == null) {
            return null;
        }
        String ownerA = CatalogueModels.name(a.eContainer());
        String ownerB = CatalogueModels.name(b.eContainer());
        if (FLOW_OUT.equals(CatalogueModels.name(a)) && FLOW_IN.equals(CatalogueModels.name(b))) {
            return ownerA + "->" + ownerB;
        }
        if (EXEC.equals(CatalogueModels.name(b))) {
            return ownerA + "-" + ownerB;
        }
        return null;
    }

    /** The class name of a resource: its edge when bound, else the last segment of its path. */
    private static String className(EObject resource) {
        if (CatalogueModels.get(resource, "baseSystemUnit") instanceof EObject c) {
            return CatalogueModels.name(c);
        }
        String path = string(resource, "refBaseSystemUnitPath");
        return path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
    }

    /** Every external interface of the instance hierarchies, by ID (first wins). */
    private static Map<String, EObject> interfacesById(Resource model) {
        Map<String, EObject> found = new HashMap<>();
        for (EObject e : hierarchyContents(model)) {
            if (e.eClass().getName().equals("InternalElement")) {
                for (EObject iface : CatalogueModels.list(e, "externalInterface")) {
                    String id = id(iface);
                    if (id != null) {
                        found.putIfAbsent(id, iface);
                    }
                }
            }
        }
        return found;
    }

    /** Every InternalLink of the instance hierarchies, in document order. */
    private static List<EObject> links(Resource model) {
        List<EObject> found = new ArrayList<>();
        for (EObject e : hierarchyContents(model)) {
            if (e.eClass().getName().equals("InternalLink")) {
                found.add(e);
            }
        }
        return found;
    }

    private static List<EObject> hierarchyContents(Resource model) {
        List<EObject> found = new ArrayList<>();
        for (EObject hierarchy : CatalogueModels.list(CaexModels.caexFile(model), "instanceHierarchy")) {
            hierarchy.eAllContents().forEachRemaining(found::add);
        }
        return found;
    }

    private static String id(EObject e) {
        return string(e, "iD");
    }

    private static String string(EObject e, String feature) {
        Object v = e == null ? null : CatalogueModels.get(e, feature);
        return v == null ? null : v.toString();
    }
}
