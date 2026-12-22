// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * Model-to-text transformation from the PMIF model of {@link PmifTransformer#transform} to a JMVA
 * model, the input of JMT's analytic solver {@code jmt.commandline.Jmt mva} (research.md R-16,
 * Principle IX). JDK XML only; the PMIF model is read reflectively (features by name), as the rest of
 * this package does.
 *
 * <p>Mapping, names and order as in the PMIF model:
 *
 * <ul>
 *   <li>each {@code OpenWorkload} → one {@code openclass}, {@code rate} = {@code arrivalParameters[0]}
 *       (times the rate factor, see {@link #document(EObject, double)});
 *   <li>each {@code Server} → one {@code listation servers="1"}, with a {@code servicetime} and a
 *       {@code visit} for every class: the {@code serviceTime} and {@code numberOfVisits} of the
 *       class's service request at that server, 0 and 0 where the class has none;
 *   <li>{@code ReferenceStation}: per class, the target of its workload's first transit (the server
 *       of the first step, rule {@code IE2OpenWorkload} of {@code aml2pmif.etl});
 *   <li>{@code algParams}: {@code algType name="MVA" tolerance="1.0E-7"}, {@code compareAlgs
 *       value="false"}.
 * </ul>
 *
 * <p>{@code ReferenceStation} and {@code algParams} are written as JMT writes them in its own
 * {@code .jmva} files, although {@code jmt/common/xml/JMTmodel.xsd} of JMT 1.5.0 does not declare
 * them; every other element follows that schema.
 *
 * <p>Stateless and thread-safe.
 */
public final class JmvaWriter {

    /** Tolerance of the MVA algorithm (research.md R-16). */
    public static final String TOLERANCE = "1.0E-7";

    private JmvaWriter() {
    }

    /** {@link #document(EObject, double)} with the arrival rates as they are. */
    public static Document document(EObject network) {
        return document(network, 1.0);
    }

    /**
     * The JMVA model of a PMIF {@code QueuingNetworkModel}.
     *
     * @param rateFactor every arrival rate is multiplied by it (the saturation reruns of
     *     {@code JmtMva} pass 1/2, 1/4, …); a finite number {@code > 0}
     * @throws IllegalArgumentException if the model is not one JMVA can hold: no server or no
     *     workload, a workload that is not open, two servers or two workloads with the same name, two
     *     service requests of one workload at one server, a service request without a server of the
     *     model or a workload of the model, a workload without a first transit to a server, or a rate,
     *     visit count or service time that is not a finite number {@code >= 0}
     */
    public static Document document(EObject network, double rateFactor) {
        if (!Double.isFinite(rateFactor) || rateFactor <= 0) {
            throw new IllegalArgumentException("rate factor '" + rateFactor + "' is not a finite number > 0");
        }
        Map<EObject, String> servers = new LinkedHashMap<>();
        for (EObject node : list(network, "nodes")) {
            if (node.eClass().getName().equals("Server")) {
                servers.put(node, unique(name(node), servers.values(), "server"));
            }
        }
        if (servers.isEmpty()) {
            throw new IllegalArgumentException("PMIF model has no server");
        }
        Map<EObject, String> workloads = new LinkedHashMap<>();
        for (EObject workload : list(network, "workloads")) {
            if (!workload.eClass().getName().equals("OpenWorkload")) {
                throw new IllegalArgumentException("workload '" + name(workload) + "' is not an OpenWorkload");
            }
            workloads.put(workload, unique(name(workload), workloads.values(), "workload"));
        }
        if (workloads.isEmpty()) {
            throw new IllegalArgumentException("PMIF model has no workload");
        }
        // (server, workload) -> request
        Map<EObject, Map<EObject, EObject>> requests = new LinkedHashMap<>();
        for (EObject request : list(network, "serviceRequests")) {
            EObject server = reference(request, "server");
            EObject workload = reference(request, "workload");
            if (!servers.containsKey(server)) {
                throw new IllegalArgumentException("service request '" + name(request) + "': server is not a Server of the model");
            }
            if (!workloads.containsKey(workload)) {
                throw new IllegalArgumentException("service request '" + name(request) + "': workload is not in the model");
            }
            if (requests.computeIfAbsent(server, s -> new LinkedHashMap<>()).put(workload, request) != null) {
                throw new IllegalArgumentException("workload '" + name(workload) + "' has two service requests at server '"
                        + name(server) + "'");
            }
        }

        Document doc = newDocument();
        Element model = doc.createElement("model");
        model.setAttribute("xmlns:xsi", "http://www.w3.org/2001/XMLSchema-instance");
        model.setAttribute("xsi:noNamespaceSchemaLocation", "JMTmodel.xsd");
        doc.appendChild(model);
        Element parameters = child(model, "parameters");

        Element classes = child(parameters, "classes");
        classes.setAttribute("number", Integer.toString(workloads.size()));
        for (Map.Entry<EObject, String> workload : workloads.entrySet()) {
            Element open = child(classes, "openclass");
            open.setAttribute("name", workload.getValue());
            open.setAttribute("rate", number(arrivalRate(workload.getKey()) * rateFactor));
        }

        Element stations = child(parameters, "stations");
        stations.setAttribute("number", Integer.toString(servers.size()));
        for (Map.Entry<EObject, String> server : servers.entrySet()) {
            Map<EObject, EObject> atServer = requests.getOrDefault(server.getKey(), Map.of());
            Element station = child(stations, "listation");
            station.setAttribute("name", server.getValue());
            station.setAttribute("servers", "1");
            Element times = child(station, "servicetimes");
            Element visits = child(station, "visits");
            for (Map.Entry<EObject, String> workload : workloads.entrySet()) {
                EObject request = atServer.get(workload.getKey());
                double time = 0;
                double count = 0;
                if (request != null) {
                    String what = "service request '" + name(request) + "' ";
                    time = checked(((Number) get(request, "serviceTime")).doubleValue(), what + "serviceTime");
                    count = checked(((Number) get(request, "numberOfVisits")).doubleValue(), what + "numberOfVisits");
                }
                Element t = child(times, "servicetime");
                t.setAttribute("customerclass", workload.getValue());
                t.setTextContent(number(time));
                Element v = child(visits, "visit");
                v.setAttribute("customerclass", workload.getValue());
                v.setTextContent(number(count));
            }
        }

        Element reference = child(parameters, "ReferenceStation");
        reference.setAttribute("number", Integer.toString(workloads.size()));
        for (Map.Entry<EObject, String> workload : workloads.entrySet()) {
            Element c = child(reference, "Class");
            c.setAttribute("name", workload.getValue());
            c.setAttribute("refStation", servers.get(firstServer(workload.getKey(), servers)));
        }

        Element algParams = child(model, "algParams");
        Element algType = child(algParams, "algType");
        algType.setAttribute("name", "MVA");
        algType.setAttribute("tolerance", TOLERANCE);
        child(algParams, "compareAlgs").setAttribute("value", "false");
        return doc;
    }

    /**
     * Writes {@link #document(EObject, double)} to {@code file} (UTF-8, indented), creating its
     * parent folders.
     */
    public static void write(EObject network, double rateFactor, Path file) throws IOException {
        Document doc = document(network, rateFactor);
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (OutputStream out = Files.newOutputStream(file)) {
            write(doc, out);
        }
    }

    /** Writes a JMVA document (UTF-8, indented). */
    public static void write(Document doc, OutputStream out) throws IOException {
        try {
            var transformer = TransformerFactory.newInstance().newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            transformer.transform(new DOMSource(doc), new StreamResult(out));
        } catch (TransformerException e) {
            throw new IOException("cannot write the JMVA model: " + e.getMessage(), e);
        }
    }

    /** The names of the servers of a PMIF model, in PMIF order: the stations of its JMVA model. */
    static List<String> serverNames(EObject network) {
        List<String> names = new ArrayList<>();
        for (EObject node : list(network, "nodes")) {
            if (node.eClass().getName().equals("Server")) {
                names.add(name(node));
            }
        }
        return names;
    }

    /**
     * Workload name → arrival rate ({@code arrivalParameters[0]}), in PMIF order: the classes of its
     * JMVA model and their rates.
     *
     * @throws IllegalArgumentException as {@link #document(EObject, double)} for the workloads
     */
    static Map<String, Double> arrivalRates(EObject network) {
        Map<String, Double> rates = new LinkedHashMap<>();
        for (EObject workload : list(network, "workloads")) {
            if (!workload.eClass().getName().equals("OpenWorkload")) {
                throw new IllegalArgumentException("workload '" + name(workload) + "' is not an OpenWorkload");
            }
            rates.put(unique(name(workload), rates.keySet(), "workload"), arrivalRate(workload));
        }
        return rates;
    }

    /** The server the workload's first transit goes to (the server of its first step). */
    private static EObject firstServer(EObject workload, Map<EObject, String> servers) {
        List<EObject> transits = list(workload, "transits");
        if (!transits.isEmpty() && get(transits.get(0), "target") instanceof EObject node && servers.containsKey(node)) {
            return node;
        }
        throw new IllegalArgumentException("workload '" + name(workload) + "' has no first transit to a server");
    }

    private static String unique(String name, Collection<String> taken, String what) {
        if (taken.contains(name)) {
            throw new IllegalArgumentException("two " + what + "s are named '" + name + "'");
        }
        return name;
    }

    private static double arrivalRate(EObject workload) {
        List<?> parameters = (List<?>) get(workload, "arrivalParameters");
        if (parameters.isEmpty()) {
            throw new IllegalArgumentException("workload '" + name(workload) + "' has no arrivalParameters");
        }
        return checked(((Number) parameters.get(0)).doubleValue(), "workload '" + name(workload) + "' arrivalParameters[0]");
    }

    private static double checked(double value, String what) {
        if (!Double.isFinite(value) || value < 0) {
            throw new IllegalArgumentException(what + ": '" + value + "' is not a finite number >= 0");
        }
        return value;
    }

    /** {@link Double#toString}: a valid {@code xs:double} ({@code 0.046}, {@code 2.0}, {@code 1.0E-7}). */
    private static String number(double value) {
        return Double.toString(value);
    }

    private static Document newDocument() {
        try {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Element child(Element parent, String tag) {
        Element e = parent.getOwnerDocument().createElement(tag);
        parent.appendChild(e);
        return e;
    }

    private static EObject reference(EObject owner, String feature) {
        Object target = get(owner, feature);
        if (!(target instanceof EObject e)) {
            throw new IllegalArgumentException(owner.eClass().getName() + " '" + name(owner) + "' has no " + feature);
        }
        return e;
    }

    private static String name(EObject e) {
        Object name = get(e, "name");
        return name == null ? "" : name.toString();
    }

    private static Object get(EObject e, String feature) {
        EStructuralFeature f = e.eClass().getEStructuralFeature(feature);
        if (f == null) {
            throw new IllegalArgumentException(e.eClass().getName() + " has no feature " + feature);
        }
        return e.eGet(f);
    }

    @SuppressWarnings("unchecked")
    private static List<EObject> list(EObject e, String feature) {
        return (List<EObject>) get(e, feature);
    }
}
