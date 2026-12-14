// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * One model argument of the runner, written {@code NAME=KIND,PATH[,METAMODEL]}
 * (contracts/runner-cli.md, research R-2).
 *
 * <p>{@code KIND} is {@code emf} (PATH is an {@code .aml} or {@code .xmi} file, METAMODEL an
 * {@code .ecore} file, required) or {@code xml} (PATH is any XML file, no METAMODEL). Parse
 * failures are usage errors and are reported as {@link IllegalArgumentException}.
 *
 * @param name the model name used by the ETL script
 * @param kind the Epsilon driver
 * @param path the model file
 * @param metamodel the {@code .ecore} file for {@link Kind#EMF}, {@code null} for {@link Kind#XML}
 */
public record ModelSpec(String name, Kind kind, Path path, Path metamodel) {

    /** The Epsilon model driver of a model argument. */
    public enum Kind {
        /** {@code InMemoryEmfModel} over the runner's resource set (research R-3). */
        EMF,
        /** {@code PlainXmlModel}. */
        XML
    }

    /**
     * Parses one {@code NAME=KIND,PATH[,METAMODEL]} argument.
     *
     * @throws IllegalArgumentException if the argument is malformed
     */
    public static ModelSpec parse(String spec) {
        int eq = spec.indexOf('=');
        if (eq <= 0) {
            throw invalid(spec, "expected NAME=KIND,PATH[,METAMODEL]");
        }
        String name = spec.substring(0, eq).trim();
        if (name.isEmpty()) {
            throw invalid(spec, "empty model name");
        }
        String[] parts = spec.substring(eq + 1).split(",", -1);
        if (parts.length < 2 || parts.length > 3) {
            throw invalid(spec, "expected NAME=KIND,PATH[,METAMODEL]");
        }
        for (String part : parts) {
            if (part.isBlank()) {
                throw invalid(spec, "empty field");
            }
        }
        Kind kind = switch (parts[0].trim().toLowerCase(Locale.ROOT)) {
            case "emf" -> Kind.EMF;
            case "xml" -> Kind.XML;
            default -> throw invalid(spec, "unknown kind '" + parts[0].trim() + "' (expected emf or xml)");
        };
        Path path = Path.of(parts[1].trim());
        Path metamodel = parts.length == 3 ? Path.of(parts[2].trim()) : null;
        if (kind == Kind.EMF && metamodel == null) {
            throw invalid(spec, "kind emf requires a metamodel (.ecore)");
        }
        if (kind == Kind.XML && metamodel != null) {
            throw invalid(spec, "kind xml takes no metamodel");
        }
        return new ModelSpec(name, kind, path, metamodel);
    }

    /**
     * Parses a list of model arguments; model names must be distinct.
     *
     * @throws IllegalArgumentException if an argument is malformed or a name is repeated
     */
    public static List<ModelSpec> parseAll(List<String> specs) {
        List<ModelSpec> result = new ArrayList<>(specs.size());
        Set<String> names = new HashSet<>();
        for (String spec : specs) {
            ModelSpec parsed = parse(spec);
            if (!names.add(parsed.name())) {
                throw new IllegalArgumentException("duplicate model name '" + parsed.name() + "'");
            }
            result.add(parsed);
        }
        return List.copyOf(result);
    }

    private static IllegalArgumentException invalid(String spec, String reason) {
        return new IllegalArgumentException("invalid model '" + spec + "': " + reason);
    }
}
