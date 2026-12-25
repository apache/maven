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
package org.apache.maven.impl.model;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.maven.api.Constants;
import org.apache.maven.api.RemoteRepository;
import org.apache.maven.api.Session;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Provides;
import org.apache.maven.api.model.Dependency;
import org.apache.maven.api.model.DependencyManagement;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.services.ModelBuilder;
import org.apache.maven.api.services.ModelBuilderRequest;
import org.apache.maven.api.services.ModelBuilderResult;
import org.apache.maven.api.services.Sources;
import org.apache.maven.api.services.model.ModelResolver;
import org.apache.maven.impl.InternalSession;
import org.apache.maven.impl.standalone.ApiRunner;
import org.eclipse.aether.transport.file.FileTransporterFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.spy;

/**
 * The effective model of an imported BOM is built once per enclosing request and shared by the modules.
 */
class DefaultModelBuilderImportCacheTest {

    private static final String GROUP = "org.example";

    @TempDir
    Path tempDir;

    private Path remote;
    private Path project;
    private InternalSession session;

    @BeforeEach
    void setup() throws IOException {
        remote = tempDir.resolve("remote");
        project = tempDir.resolve("project");
        Files.createDirectories(project.resolve(".mvn"));
        Session standalone = ApiRunner.createSession(
                injector -> injector.bindInstance(DefaultModelBuilderImportCacheTest.class, this),
                tempDir.resolve("local"));
        session = spy(InternalSession.from(standalone.withRemoteRepositories(List.of(standalone.createRemoteRepository(
                RemoteRepository.CENTRAL_ID, remote.toUri().toString())))));
    }

    @Provides
    @Named(FileTransporterFactory.NAME)
    static FileTransporterFactory newFileTransporterFactory() {
        return new FileTransporterFactory();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1", "4"})
    void importedBomIsLoadedOnceAndEachImportKeepsItsExclusions(String parallelism) throws IOException {
        publishBom(managed("lib-a", "1.0") + managed("lib-b", "2.0"));
        writeReactor(importing(""), importing(exclusion("lib-a")), importing(exclusion("lib-b")), "");

        ModelBuilderResult result = build(parallelism);

        assertEquals(1, bomLoads());
        assertEquals(Map.of("lib-a", "1.0", "lib-b", "2.0"), managedVersions(result, "m0"));
        assertEquals(Map.of("lib-b", "2.0"), managedVersions(result, "m1"));
        assertEquals(Map.of("lib-a", "1.0"), managedVersions(result, "m2"));
        assertEquals(Map.of(), managedVersions(result, "m3"));
    }

    @Test
    void modulesWithDifferentRepositoriesLoadTheirOwnBom() throws IOException {
        publishBom(managed("lib-a", "1.0"));
        String extra = "<repositories><repository><id>extra</id><url>"
                + tempDir.resolve("extra").toUri() + "</url></repository></repositories>";
        writeReactor(importing(""), extra + importing(""), importing(""));

        build("1");

        assertEquals(2, bomLoads());
    }

    @Test
    void reactorBomChangedBetweenBuildsOfOneSessionIsReadAgain() throws IOException {
        String bom = "<groupId>" + GROUP + "</groupId><artifactId>bom</artifactId><version>1.0</version>"
                + "<packaging>pom</packaging>";
        writeReactor("", importing(""), importing(""));
        Path bomPom = project.resolve("m0/pom.xml");
        write(bomPom, bom + dependencyManagement(managed("lib-a", "1.0")));
        ModelBuilder.ModelBuilderSession builder =
                session.getService(ModelBuilder.class).newSession();

        // like the project builder, which passes a new lifecycle bindings injector with every request
        ModelBuilderResult first = builder.build(
                request("1").lifecycleBindingsInjector((m, r, p) -> m).build());
        write(bomPom, bom + dependencyManagement(managed("lib-a", "2.0")));
        ModelBuilderResult second = session.getService(ModelBuilder.class)
                .newSession()
                .build(request("1")
                        .lifecycleBindingsInjector((m, r, p) -> m.withName("second"))
                        .build());

        assertEquals(Map.of("lib-a", "1.0"), managedVersions(first, "m1"));
        assertEquals(Map.of("lib-a", "2.0"), managedVersions(second, "m1"));
        assertEquals(Map.of("lib-a", "2.0"), managedVersions(second, "m2"));
    }

    private ModelBuilderRequest.ModelBuilderRequestBuilder request(String parallelism) {
        return ModelBuilderRequest.builder()
                .session(session)
                .requestType(ModelBuilderRequest.RequestType.BUILD_PROJECT)
                .recursive(true)
                .userProperties(Map.of(Constants.MAVEN_MODEL_BUILDER_PARALLELISM, parallelism))
                .source(Sources.buildSource(project.resolve("pom.xml")));
    }

    private ModelBuilderResult build(String parallelism) {
        return session.getService(ModelBuilder.class)
                .newSession()
                .build(request(parallelism).build());
    }

    private long bomLoads() {
        return mockingDetails(session).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("request")
                        && i.getRawArguments()[0] instanceof ModelResolver.ModelResolverRequest r
                        && r.artifactId().equals("bom"))
                .count();
    }

    private static Model model(ModelBuilderResult result, String artifactId) {
        return results(result)
                .map(ModelBuilderResult::getEffectiveModel)
                .filter(m -> artifactId.equals(m.getArtifactId()))
                .findFirst()
                .orElseThrow();
    }

    private static Stream<ModelBuilderResult> results(ModelBuilderResult result) {
        return Stream.concat(
                Stream.of(result), result.getChildren().stream().flatMap(DefaultModelBuilderImportCacheTest::results));
    }

    private static Map<String, String> managedVersions(ModelBuilderResult result, String module) {
        DependencyManagement management = model(result, module).getDependencyManagement();
        return management == null
                ? Map.of()
                : management.getDependencies().stream()
                        .collect(Collectors.toMap(Dependency::getArtifactId, Dependency::getVersion));
    }

    private void writeReactor(String... bodies) throws IOException {
        StringBuilder modules = new StringBuilder();
        for (int i = 0; i < bodies.length; i++) {
            modules.append("<module>m").append(i).append("</module>");
            write(
                    project.resolve("m" + i + "/pom.xml"),
                    "<parent><groupId>" + GROUP + "</groupId><artifactId>root</artifactId><version>1.0</version>"
                            + "</parent><artifactId>m" + i + "</artifactId>" + bodies[i]);
        }
        write(
                project.resolve("pom.xml"),
                "<groupId>" + GROUP + "</groupId><artifactId>root</artifactId><version>1.0</version>"
                        + "<packaging>pom</packaging><modules>" + modules + "</modules>");
    }

    private static String importing(String exclusions) {
        return dependencyManagement("<dependency><groupId>" + GROUP + "</groupId><artifactId>bom"
                + "</artifactId><version>1.0</version><type>pom</type><scope>import</scope>" + exclusions
                + "</dependency>");
    }

    private static String exclusion(String artifactId) {
        return "<exclusions><exclusion><groupId>" + GROUP + "</groupId><artifactId>" + artifactId
                + "</artifactId></exclusion></exclusions>";
    }

    private static String managed(String artifactId, String version) {
        return "<dependency><groupId>" + GROUP + "</groupId><artifactId>" + artifactId + "</artifactId><version>"
                + version + "</version></dependency>";
    }

    private static String dependencyManagement(String dependencies) {
        return "<dependencyManagement><dependencies>" + dependencies + "</dependencies></dependencyManagement>";
    }

    private void publishBom(String managed) throws IOException {
        write(
                remote.resolve("org/example/bom/1.0/bom-1.0.pom"),
                "<groupId>" + GROUP + "</groupId><artifactId>bom</artifactId><version>1.0</version>"
                        + "<packaging>pom</packaging>" + dependencyManagement(managed));
    }

    private static void write(Path pom, String body) throws IOException {
        Files.createDirectories(pom.getParent());
        Files.writeString(pom, "<project><modelVersion>4.0.0</modelVersion>" + body + "</project>");
    }
}
