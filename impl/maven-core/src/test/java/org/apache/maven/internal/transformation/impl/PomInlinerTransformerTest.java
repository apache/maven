/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.internal.transformation.impl;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.maven.api.model.Model;
import org.apache.maven.impl.model.DefaultInterpolator;
import org.apache.maven.model.v4.MavenStaxReader;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.installation.InstallRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class PomInlinerTransformerTest {

    private static final String POM = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">\n"
            + "  <modelVersion>4.0.0</modelVersion>\n"
            + "  <groupId>org.example</groupId>\n"
            + "  <artifactId>demo</artifactId>\n"
            + "  <version>${revision}</version>\n"
            + "  <packaging>pom</packaging>\n"
            + "</project>\n";

    @TempDir
    Path tempDir;

    @Test
    void inlinesPlainValue() throws Exception {
        Model model = inline(Map.of("revision", "1.0.0"));

        assertEquals("1.0.0", model.getVersion());
    }

    @Test
    void escapesXmlSpecialCharacters() throws Exception {
        Model model = inline(Map.of("revision", "1.0&\"x'<y>"));

        assertEquals("1.0&\"x'<y>", model.getVersion());
    }

    @Test
    void valueCannotInjectElements() throws Exception {
        String value = "1.0</version><description>injected</description><version>2.0";

        Model model = inline(Map.of("revision", value));

        assertEquals(value, model.getVersion());
        assertNull(model.getDescription());
    }

    @Test
    void nestedValueIsEscapedOnce() throws Exception {
        Model model = inline(Map.of("revision", "1.0-${sha1}", "sha1", "a&b"));

        assertEquals("1.0-a&b", model.getVersion());
    }

    @Test
    void leavesPomUntouchedWhenNothingNeedsInlining() throws Exception {
        Path pom = writePom();
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(h -> false);
        Artifact artifact = pomArtifact(pom);

        List<Artifact> result = remap(session, artifact);

        assertSame(artifact, result.get(0));
    }

    @Test
    void xmlEscapeHandlesNullAndPlainValues() {
        assertNull(PomInlinerTransformer.xmlEscape(null));
        assertEquals("1.0.0", PomInlinerTransformer.xmlEscape("1.0.0"));
        assertEquals("&amp;&lt;&gt;&quot;&apos;", PomInlinerTransformer.xmlEscape("&<>\"'"));
    }

    private Model inline(Map<String, String> properties) throws Exception {
        Path pom = writePom();
        DefaultRepositorySystemSession session = new DefaultRepositorySystemSession(h -> false);
        Set<String> needsInlining = ConcurrentHashMap.newKeySet();
        properties.forEach((key, value) -> {
            session.setConfigProperty(key, value);
            needsInlining.add(key);
        });
        session.getData().set(PomInlinerTransformer.class.getName() + ".needsInlining", needsInlining);

        List<Artifact> result = remap(session, pomArtifact(pom));

        try (InputStream is = Files.newInputStream(result.get(0).getPath())) {
            return new MavenStaxReader().read(is);
        }
    }

    private List<Artifact> remap(DefaultRepositorySystemSession session, Artifact artifact) {
        PomInlinerTransformer transformer = new PomInlinerTransformer(new DefaultInterpolator());
        InstallRequest request = new InstallRequest().setArtifacts(List.of(artifact));
        return new ArrayList<>(
                transformer.remapInstallArtifacts(session, request).getArtifacts());
    }

    private Path writePom() throws Exception {
        Path pom = tempDir.resolve("pom.xml");
        Files.writeString(pom, POM);
        return pom;
    }

    private static Artifact pomArtifact(Path pom) {
        return new DefaultArtifact("org.example", "demo", "", "pom", "${revision}").setPath(pom);
    }
}
