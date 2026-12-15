// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAnnotation;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EDataType;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.BasicExtendedMetaData;
import org.eclipse.emf.ecore.util.ExtendedMetaData;
import org.eclipse.emf.ecore.xmi.XMLResource;
import org.eclipse.emf.ecore.xmi.impl.EcoreResourceFactoryImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.eclipse.emf.ecore.xmi.impl.XMLResourceFactoryImpl;
import org.eclipse.emf.ecore.xml.type.XMLTypePackage;

/**
 * The runner's own EMF {@link ResourceSet} holding metamodels and models (research R-3).
 *
 * <ul>
 *   <li>every {@code .ecore} is loaded as XMI and every {@link EPackage} it contains (several roots
 *       per file, as in {@code Table.ecore}, and their sub-packages) is registered by {@code nsURI};
 *   <li>a package with an empty {@code nsURI} gets its {@code name} as {@code nsURI}, in memory only
 *       (the {@code .ecore} file is never written, Principle III);
 *   <li>a data type named {@code String} without instance class (as in {@code Table.ecore}) gets
 *       {@code java.lang.String}, in memory only;
 *   <li>extension {@code aml} is read and written as plain XML with
 *       {@link XMLResource#OPTION_EXTENDED_META_DATA} (CAEX30.ecore is XSD-derived);
 *       {@code xmi} (and any other extension) as XMI;
 *   <li>a load failure raises {@link LoadException} with the file name and the parser message
 *       (contracts/runner-cli.md §Exit codes).
 * </ul>
 */
public final class Metamodels {

    /** A metamodel or model that cannot be read; the message names the file and the cause. */
    public static final class LoadException extends Exception {
        private static final long serialVersionUID = 1L;

        LoadException(Path file, String cause) {
            super("cannot load '" + file + "': " + cause);
        }
    }

    private final ResourceSet resourceSet = new ResourceSetImpl();

    /** Creates an empty resource set with the {@code ecore}, {@code aml} and {@code xmi} bindings. */
    public Metamodels() {
        EPackage.Registry registry = resourceSet.getPackageRegistry();
        // CAEX30.ecore types its attributes with XMLType (research R-3).
        registry.put(EcorePackage.eNS_URI, EcorePackage.eINSTANCE);
        registry.put(XMLTypePackage.eNS_URI, XMLTypePackage.eINSTANCE);

        Map<String, Object> factories = resourceSet.getResourceFactoryRegistry().getExtensionToFactoryMap();
        factories.put("ecore", new EcoreResourceFactoryImpl());
        factories.put("aml", new ExtendedMetaDataXmlFactory());
        factories.put("xmi", new XMIResourceFactoryImpl());
        factories.put(Resource.Factory.Registry.DEFAULT_EXTENSION, new XMIResourceFactoryImpl());
    }

    /** The resource set shared by all metamodels and models of one runner invocation. */
    public ResourceSet resourceSet() {
        return resourceSet;
    }

    /**
     * Loads an {@code .ecore} file and registers its packages by {@code nsURI}.
     *
     * @return the root packages of the file, in file order
     * @throws LoadException if the file is missing, malformed or holds no package
     */
    public List<EPackage> loadMetamodel(Path ecore) throws LoadException {
        Resource resource = load(ecore);
        List<EPackage> roots = new ArrayList<>();
        for (EObject root : resource.getContents()) {
            if (root instanceof EPackage p) {
                roots.add(p);
                register(p);
            }
        }
        if (roots.isEmpty()) {
            resourceSet.getResources().remove(resource);
            throw new LoadException(ecore, "no EPackage found");
        }
        return List.copyOf(roots);
    }

    /**
     * Loads a model file ({@code .aml} with ExtendedMetaData, otherwise XMI); its metamodels must
     * have been loaded with {@link #loadMetamodel(Path)} before.
     *
     * @throws LoadException if the file is missing or cannot be parsed
     */
    public Resource loadModel(Path model) throws LoadException {
        return load(model);
    }

    /**
     * Creates an empty resource for a target model; nothing is written until it is saved.
     */
    public Resource createModel(Path model) {
        return resourceSet.createResource(uriOf(model));
    }

    private void register(EPackage p) {
        String nsUri = p.getNsURI();
        if (nsUri == null || nsUri.isEmpty()) {
            // In memory only: Table.ecore has no nsURI (research R-3).
            p.setNsURI(p.getName());
        }
        completeStringDataTypes(p);
        completeExtendedMetaData(p);
        resourceSet.getPackageRegistry().put(p.getNsURI(), p);
        for (EPackage sub : p.getESubpackages()) {
            register(sub);
        }
    }

    /**
     * Gives, in memory only, every {@link EDataType} named {@code String} that has no
     * {@code instanceClassName} the instance class {@code java.lang.String} (research R-3). Such a
     * data type ({@code PrimitiveTypes!String} of {@code Table.ecore}, typing {@code Cell.content})
     * otherwise accepts no value at all: EMF rejects every {@code eSet} and loads every value as
     * {@code null}. Other data types are left untouched; the file itself is never written
     * (Principle III).
     */
    private static void completeStringDataTypes(EPackage p) {
        for (EClassifier classifier : p.getEClassifiers()) {
            if (classifier instanceof EDataType dataType && !(classifier instanceof EEnum)
                    && "String".equals(dataType.getName())
                    && (dataType.getInstanceClassName() == null || dataType.getInstanceClassName().isEmpty())) {
                dataType.setInstanceClassName(String.class.getName());
            }
        }
    }

    /**
     * Completes, in memory only, the ExtendedMetaData of an XSD-derived package (one carrying a
     * package-level ExtendedMetaData annotation, as {@code CAEX30.ecore}); other packages are left
     * untouched. Two gaps of {@code CAEX30.ecore} would otherwise prevent reading CAEX 3.0
     * documents (contracts/plant-model.md, research R-3); the file itself is never written
     * (Principle III):
     *
     * <ul>
     *   <li>the package says {@code qualified=false}, i.e. no XML namespace, while its features are
     *       declared in {@code ##targetNamespace} and documents use the namespace
     *       {@code http://www.dke.de/CAEX/300}: the package is marked qualified;
     *   <li>the containments added to the XSD-derived classes ({@code InterfaceClass.interfaceClass},
     *       {@code RoleClass.roleClass}, {@code SystemUnitClass.systemUnitClass},
     *       {@code CAEXBasicObject.additionalInformation}, {@code AttributeLib.attributeType}) have no
     *       XML name: each is mapped to the element named as the feature with a capital first letter
     *       ({@code InterfaceClass}, {@code RoleClass}, ...), the CAEX 3.0 element names.
     * </ul>
     */
    private static void completeExtendedMetaData(EPackage p) {
        EAnnotation packageAnnotation = p.getEAnnotation(ExtendedMetaData.ANNOTATION_URI);
        if (packageAnnotation == null) {
            return;
        }
        packageAnnotation.getDetails().put("qualified", "true");
        for (EClassifier classifier : p.getEClassifiers()) {
            // Not only annotated classes: AttributeLib (CAEXFile.attributeTypeLib) has no class
            // annotation, but its attributeType containment still needs the AttributeType name.
            if (!(classifier instanceof EClass eClass)) {
                continue;
            }
            for (EReference reference : eClass.getEReferences()) {
                if (reference.isContainment() && reference.getEAnnotation(ExtendedMetaData.ANNOTATION_URI) == null) {
                    EAnnotation annotation = EcoreFactory.eINSTANCE.createEAnnotation();
                    annotation.setSource(ExtendedMetaData.ANNOTATION_URI);
                    String name = reference.getName();
                    annotation.getDetails().put("kind", "element");
                    annotation.getDetails().put("name", Character.toUpperCase(name.charAt(0)) + name.substring(1));
                    annotation.getDetails().put("namespace", "##targetNamespace");
                    reference.getEAnnotations().add(annotation);
                }
            }
        }
    }

    private Resource load(Path file) throws LoadException {
        if (!Files.isRegularFile(file)) {
            throw new LoadException(file, "file not found");
        }
        Resource resource = resourceSet.createResource(uriOf(file));
        if (resource == null) {
            throw new LoadException(file, "no resource factory for this file");
        }
        try {
            resource.load(null);
        } catch (Exception e) {
            resourceSet.getResources().remove(resource);
            throw new LoadException(file, messageOf(e));
        }
        if (!resource.getErrors().isEmpty()) {
            String message = resource.getErrors().get(0).getMessage();
            resourceSet.getResources().remove(resource);
            throw new LoadException(file, message);
        }
        return resource;
    }

    private static String messageOf(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t
                && (t.getMessage() == null || t.getMessage().equals(t.getCause().toString()))) {
            t = t.getCause();
        }
        String message = t.getMessage();
        return message == null || message.isBlank() ? t.getClass().getSimpleName() : message;
    }

    private static URI uriOf(Path file) {
        return URI.createFileURI(file.toAbsolutePath().normalize().toString());
    }

    /**
     * {@code .aml} files: plain XML read and written with ExtendedMetaData (research R-3). The
     * metadata is bound to this resource set's package registry: {@code Boolean.TRUE} alone would
     * look packages up in the global registry, where the runner registers nothing.
     */
    private final class ExtendedMetaDataXmlFactory extends XMLResourceFactoryImpl {
        @Override
        public Resource createResource(URI uri) {
            XMLResource resource = (XMLResource) super.createResource(uri);
            ExtendedMetaData metaData = new BasicExtendedMetaData(resourceSet.getPackageRegistry());
            resource.getDefaultLoadOptions().put(XMLResource.OPTION_EXTENDED_META_DATA, metaData);
            resource.getDefaultSaveOptions().put(XMLResource.OPTION_EXTENDED_META_DATA, metaData);
            resource.getDefaultSaveOptions().put(XMLResource.OPTION_ENCODING, "UTF-8");
            return resource;
        }
    }
}
