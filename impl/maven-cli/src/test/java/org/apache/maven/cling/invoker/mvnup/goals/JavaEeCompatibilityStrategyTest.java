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
package org.apache.maven.cling.invoker.mvnup.goals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import eu.maveniverse.domtrip.Document;
import org.apache.maven.cling.invoker.mvnup.UpgradeContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link JavaEeCompatibilityStrategy}.
 *
 * @see <a href="https://github.com/apache/maven/issues/14163">#14163</a>
 */
@DisplayName("JavaEeCompatibilityStrategy")
class JavaEeCompatibilityStrategyTest {

    private JavaEeCompatibilityStrategy strategy;

    @BeforeEach
    void setUp() {
        strategy = new JavaEeCompatibilityStrategy();
    }

    @Nested
    @DisplayName("Applicability")
    class ApplicabilityTests {

        @Test
        @DisplayName("should be applicable when --all is true")
        void applicableWithAll() {
            assertTrue(strategy.isApplicable(TestUtils.createMockContext(TestUtils.createOptionsWithAll(true))));
        }

        @Test
        @DisplayName("should be applicable with default options")
        void applicableWithDefaults() {
            assertTrue(strategy.isApplicable(TestUtils.createMockContext()));
        }

        @Test
        @DisplayName("should be applicable when --model is true")
        void applicableWithModel() {
            assertTrue(strategy.isApplicable(TestUtils.createMockContext(TestUtils.createOptionsWithFixModel(true))));
        }

        @Test
        @DisplayName("should not be applicable when --model is false")
        void notApplicableWithModelFalse() {
            assertFalse(strategy.isApplicable(TestUtils.createMockContext(TestUtils.createOptionsWithFixModel(false))));
        }
    }

    @Nested
    @DisplayName("Dependency Injection")
    class DependencyInjectionTests {

        @TempDir
        Path tempDir;

        private Path writePom(String pomXml) throws Exception {
            Path pomPath = tempDir.resolve("pom.xml");
            Files.writeString(pomPath, pomXml);
            return pomPath;
        }

        private void writeJavaSource(String relativePath, String content) throws Exception {
            Path file = tempDir.resolve(relativePath);
            Files.createDirectories(file.getParent());
            Files.writeString(file, content);
        }

        @Test
        @DisplayName("should inject jaxb-api when javax.xml.bind is imported")
        void shouldInjectJaxbApi() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .build());
            writeJavaSource("src/main/java/com/example/Foo.java", """
                    package com.example;
                    import javax.xml.bind.annotation.XmlElement;
                    public class Foo {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(1, result.modifiedPoms().size());
            String updated = DomUtils.toXml(doc);
            assertTrue(updated.contains("<groupId>javax.xml.bind</groupId>"));
            assertTrue(updated.contains("<artifactId>jaxb-api</artifactId>"));
            assertTrue(updated.contains("<version>2.3.1</version>"));
            assertFalse(updated.contains("<scope>test</scope>"));
        }

        @Test
        @DisplayName("should inject javax.annotation-api when javax.annotation is imported")
        void shouldInjectAnnotationApi() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .build());
            writeJavaSource("src/main/java/com/example/Bar.java", """
                    package com.example;
                    import javax.annotation.PostConstruct;
                    public class Bar {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(1, result.modifiedPoms().size());
            String updated = DomUtils.toXml(doc);
            assertTrue(updated.contains("<groupId>javax.annotation</groupId>"));
            assertTrue(updated.contains("<artifactId>javax.annotation-api</artifactId>"));
            assertTrue(updated.contains("<version>1.3.2</version>"));
        }

        @Test
        @DisplayName("should inject jaxws-api and javax.activation-api when imported")
        void shouldInjectJaxwsAndActivationApis() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .build());
            writeJavaSource("src/main/java/com/example/Service.java", """
                    package com.example;
                    import javax.xml.ws.WebServiceClient;
                    import javax.activation.DataHandler;
                    public class Service {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(1, result.modifiedPoms().size());
            String updated = DomUtils.toXml(doc);
            assertTrue(updated.contains("<groupId>javax.xml.ws</groupId>"));
            assertTrue(updated.contains("<artifactId>jaxws-api</artifactId>"));
            assertTrue(updated.contains("<groupId>javax.activation</groupId>"));
            assertTrue(updated.contains("<artifactId>javax.activation-api</artifactId>"));
        }

        @Test
        @DisplayName("should ignore javax.annotation.processing imports (present in java.compiler)")
        void shouldIgnoreAnnotationProcessing() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .build());
            writeJavaSource("src/main/java/com/example/MyProcessor.java", """
                    package com.example;
                    import javax.annotation.processing.AbstractProcessor;
                    import javax.annotation.processing.RoundEnvironment;
                    public class MyProcessor {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(0, result.modifiedPoms().size());
        }

        @Test
        @DisplayName("should add test scope when API is only imported in src/test/java")
        void shouldAddTestScopeForTestOnlyUsage() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .build());
            writeJavaSource("src/test/java/com/example/FooTest.java", """
                    package com.example;
                    import javax.xml.bind.JAXBContext;
                    public class FooTest {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(1, result.modifiedPoms().size());
            String updated = DomUtils.toXml(doc);
            assertTrue(updated.contains("<artifactId>jaxb-api</artifactId>"));
            assertTrue(updated.contains("<scope>test</scope>"));
        }

        @Test
        @DisplayName("should not duplicate already declared or equivalent dependency")
        void shouldNotDuplicateExistingDependency() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .dependency("jakarta.xml.bind", "jakarta.xml.bind-api", "2.3.3")
                    .dependency("com.google.code.findbugs", "jsr305", "3.0.2")
                    .build());
            writeJavaSource("src/main/java/com/example/Foo.java", """
                    package com.example;
                    import javax.xml.bind.JAXBContext;
                    import javax.annotation.Nullable;
                    public class Foo {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(0, result.modifiedPoms().size());
        }

        @Test
        @DisplayName("should omit version when dependency is in dependencyManagement")
        void shouldOmitVersionWhenManaged() throws Exception {
            String pomXml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                        <modelVersion>4.0.0</modelVersion>
                        <groupId>com.example</groupId>
                        <artifactId>test</artifactId>
                        <version>1.0.0</version>
                        <dependencyManagement>
                            <dependencies>
                                <dependency>
                                    <groupId>javax.xml.bind</groupId>
                                    <artifactId>jaxb-api</artifactId>
                                    <version>2.3.0</version>
                                </dependency>
                            </dependencies>
                        </dependencyManagement>
                    </project>
                    """;
            Path pomPath = writePom(pomXml);
            writeJavaSource("src/main/java/com/example/Foo.java", """
                    package com.example;
                    import javax.xml.bind.JAXBContext;
                    public class Foo {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(1, result.modifiedPoms().size());
            String updated = DomUtils.toXml(doc);
            assertFalse(updated.contains("<version>2.3.1</version>"));
            assertTrue(updated.contains("<artifactId>jaxb-api</artifactId>"));
        }

        @Test
        @DisplayName("should skip pom packaging")
        void shouldSkipPomPackaging() throws Exception {
            Path pomPath = writePom(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("parent")
                    .version("1.0.0")
                    .packaging("pom")
                    .build());
            writeJavaSource("src/main/java/com/example/Foo.java", """
                    package com.example;
                    import javax.xml.bind.JAXBContext;
                    public class Foo {}
                    """);

            Document doc = Document.of(Files.readString(pomPath));
            UpgradeContext context = TestUtils.createMockContext(tempDir);

            UpgradeResult result = strategy.doApply(context, Map.of(pomPath, doc));

            assertEquals(0, result.modifiedPoms().size());
        }

        @Test
        @DisplayName("should be a no-op when source directory does not exist")
        void shouldHandleMissingSourceDirectory() {
            Document doc = Document.of(PomBuilder.create()
                    .groupId("com.example")
                    .artifactId("test")
                    .version("1.0.0")
                    .build());
            UpgradeContext context = TestUtils.createMockContext();

            UpgradeResult result = strategy.doApply(context, Map.of(Paths.get("/nonexistent/pom.xml"), doc));

            assertEquals(0, result.modifiedPoms().size());
        }
    }
}
