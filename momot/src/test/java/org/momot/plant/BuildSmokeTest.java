// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import org.junit.jupiter.api.Test;

/** The build of T001: system properties of surefire/failsafe and the MOMoT classpath jar (research R-2, R-14). */
class BuildSmokeTest {

    /** Surefire runs the tests in the project folder, {@code momot}. */
    private static final Path PROJECT_DIR = Path.of("").toAbsolutePath();

    @Test
    void repoRootPointsAtThePublicChain() throws IOException {
        String repoRoot = System.getProperty("momot.repo.root");
        assertNotNull(repoRoot, "system property momot.repo.root is not set");
        Path etl = Path.of(repoRoot, "transformations", "aml2pmif.etl");
        assertTrue(Files.isRegularFile(etl), "no aml2pmif.etl under " + repoRoot);
    }

    @Test
    void tempDirIsUnderBuildTmp() throws IOException {
        Path tmp = Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        Path buildTmp = PROJECT_DIR.resolve("build/tmp").toRealPath();
        assertTrue(tmp.startsWith(buildTmp), "java.io.tmpdir " + tmp + " is not under " + buildTmp);
    }

    @Test
    void momotClasspathJarHasClassPath() throws IOException {
        Path jar = PROJECT_DIR.resolve("build/momot-classpath.jar");
        assertTrue(Files.isRegularFile(jar), "missing " + jar);
        try (JarFile file = new JarFile(jar.toFile())) {
            Manifest manifest = file.getManifest();
            assertNotNull(manifest, "no manifest in " + jar);
            String classPath = manifest.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
            assertNotNull(classPath, "no Class-Path in " + jar);
            assertFalse(classPath.isBlank(), "empty Class-Path in " + jar);
        }
    }
}
