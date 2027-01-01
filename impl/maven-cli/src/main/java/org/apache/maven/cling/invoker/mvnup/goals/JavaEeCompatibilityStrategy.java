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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import eu.maveniverse.domtrip.Document;
import eu.maveniverse.domtrip.Element;
import org.apache.maven.api.cli.mvnup.UpgradeOptions;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Priority;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.model.Dependency;
import org.apache.maven.api.model.Model;
import org.apache.maven.cling.invoker.mvnup.UpgradeContext;

import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.ARTIFACT_ID;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.BUILD;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.DEPENDENCIES;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.DEPENDENCY;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.DEPENDENCY_MANAGEMENT;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.GROUP_ID;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.PACKAGING;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.SCOPE;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.SOURCE_DIRECTORY;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.TEST_SOURCE_DIRECTORY;

/**
 * Strategy for injecting explicit Java EE API dependencies when Java source files
 * import packages removed from the JDK in Java 11 (JEP 320).
 *
 * <p>Projects targeting Java 8 ({@code --source 8}) can use JDK-bundled Java EE packages
 * such as {@code javax.xml.bind.*}, {@code javax.annotation.*}, {@code javax.xml.ws.*},
 * and {@code javax.activation.*} without declaring Maven dependencies. When built on
 * JDK 17+ (required by Maven 4), compilation fails unless those APIs are provided as
 * explicit dependencies.
 *
 * @see <a href="https://openjdk.org/jeps/320">JEP 320: Remove the Java EE and CORBA Modules</a>
 * @see <a href="https://github.com/apache/maven/issues/14163">#14163</a>
 */
@Named
@Singleton
@Priority(19)
public class JavaEeCompatibilityStrategy extends AbstractUpgradeStrategy {

    record JavaEeApi(
            String packagePrefix,
            String groupId,
            String artifactId,
            String version,
            Set<String> equivalentCoordinates) {
        boolean matchesCoordinate(String gid, String aid) {
            return gid != null && aid != null && equivalentCoordinates.contains(gid + ":" + aid);
        }
    }

    static final List<JavaEeApi> REMOVED_JAVA_EE_APIS = List.of(
            new JavaEeApi(
                    "javax.xml.bind",
                    "javax.xml.bind",
                    "jaxb-api",
                    "2.3.1",
                    Set.of("javax.xml.bind:jaxb-api", "jakarta.xml.bind:jakarta.xml.bind-api")),
            new JavaEeApi(
                    "javax.annotation",
                    "javax.annotation",
                    "javax.annotation-api",
                    "1.3.2",
                    Set.of(
                            "javax.annotation:javax.annotation-api",
                            "jakarta.annotation:jakarta.annotation-api",
                            "com.google.code.findbugs:jsr305",
                            "org.apache.geronimo.specs:geronimo-annotation_1.3_spec",
                            "org.apache.geronimo.specs:geronimo-annotation_1.2_spec",
                            "org.apache.tomcat:tomcat-annotations-api")),
            new JavaEeApi(
                    "javax.xml.ws",
                    "javax.xml.ws",
                    "jaxws-api",
                    "2.3.1",
                    Set.of("javax.xml.ws:jaxws-api", "jakarta.xml.ws:jakarta.xml.ws-api")),
            new JavaEeApi(
                    "javax.activation",
                    "javax.activation",
                    "javax.activation-api",
                    "1.2.0",
                    Set.of(
                            "javax.activation:javax.activation-api",
                            "jakarta.activation:jakarta.activation-api",
                            "com.sun.activation:javax.activation",
                            "javax.activation:activation")));

    private static final Pattern JAVA_EE_IMPORT_PATTERN = Pattern.compile(
            "^\\s*import\\s+(?:static\\s+)?(javax\\.(?:xml\\.bind|annotation|xml\\.ws|activation))\\b(?:\\.([a-zA-Z0-9_]+))?");

    private static final String DEFAULT_SOURCE_DIR = "src/main/java";
    private static final String DEFAULT_TEST_SOURCE_DIR = "src/test/java";

    @Override
    public boolean isApplicable(UpgradeContext context) {
        UpgradeOptions options = getOptions(context);

        if (options.all().orElse(false)) {
            return true;
        }

        boolean noOptionsSpecified = options.all().isEmpty()
                && options.infer().isEmpty()
                && options.model().isEmpty()
                && options.plugins().isEmpty()
                && options.modelVersion().isEmpty();

        boolean allOptionsDisabled = options.all().map(v -> !v).orElse(false)
                && options.infer().map(v -> !v).orElse(false)
                && options.model().map(v -> !v).orElse(false)
                && options.plugins().map(v -> !v).orElse(false)
                && options.modelVersion().isEmpty();

        if (noOptionsSpecified || allOptionsDisabled) {
            return true;
        }

        if (options.model().isPresent()) {
            return options.model().get();
        }

        return false;
    }

    @Override
    public String getDescription() {
        return "Adding missing Java EE API dependencies removed in Java 11";
    }

    @Override
    protected UpgradeResult doApply(UpgradeContext context, Map<Path, Document> pomMap) {
        Set<Path> processedPoms = new HashSet<>();
        Set<Path> modifiedPoms = new HashSet<>();
        Set<Path> errorPoms = new HashSet<>();

        for (Map.Entry<Path, Document> entry : pomMap.entrySet()) {
            Path pomPath = entry.getKey();
            Document pomDocument = entry.getValue();
            processedPoms.add(pomPath);

            context.info(pomPath + " (checking for JEP 320 Java EE API usage)");
            context.indent();

            try {
                boolean modified = injectMissingJavaEeApis(context, pomPath, pomDocument);
                if (modified) {
                    logChange(context, "Added missing Java EE API dependencies");
                    modifiedPoms.add(pomPath);
                } else {
                    context.success("No missing Java EE API dependencies needed");
                }
            } catch (Exception e) {
                context.failure("Failed to check Java EE API compatibility: " + e.getMessage());
                errorPoms.add(pomPath);
            } finally {
                context.unindent();
            }
        }

        return new UpgradeResult(processedPoms, modifiedPoms, errorPoms);
    }

    private boolean injectMissingJavaEeApis(UpgradeContext context, Path pomPath, Document pomDocument)
            throws IOException {
        Element root = pomDocument.root();
        if ("pom".equals(root.childTextTrimmed(PACKAGING))) {
            return false;
        }

        Path projectDir = pomPath.getParent();
        if (projectDir == null || !Files.isDirectory(projectDir)) {
            return false;
        }

        Path mainSourceDir = resolveSourceDir(projectDir, root, SOURCE_DIRECTORY, DEFAULT_SOURCE_DIR);
        Path testSourceDir = resolveSourceDir(projectDir, root, TEST_SOURCE_DIRECTORY, DEFAULT_TEST_SOURCE_DIR);

        Set<JavaEeApi> mainApis = scanSourceDirectory(mainSourceDir);
        Set<JavaEeApi> testApis = scanSourceDirectory(testSourceDir);

        if (mainApis.isEmpty() && testApis.isEmpty()) {
            return false;
        }

        Set<JavaEeApi> allNeeded = new LinkedHashSet<>(mainApis);
        allNeeded.addAll(testApis);

        Model effectiveModel = tryBuildEffectiveModel(context, pomPath);
        boolean modified = false;

        for (JavaEeApi api : allNeeded) {
            if (isDependencyDeclared(root, effectiveModel, api)) {
                context.detail("Java EE API " + api.groupId() + ":" + api.artifactId() + " already declared");
                continue;
            }

            boolean testOnly = !mainApis.contains(api);
            boolean managed = isDependencyManaged(root, effectiveModel, api);
            addDependency(root, api, managed, testOnly, context);
            modified = true;
        }

        return modified;
    }

    private static Path resolveSourceDir(Path projectDir, Element root, String elementName, String defaultPath) {
        Element build = root.childElement(BUILD).orElse(null);
        if (build != null) {
            String configured = build.childTextTrimmed(elementName);
            if (configured != null && !configured.isEmpty() && !configured.contains("${")) {
                Path resolved = projectDir.resolve(configured).normalize();
                if (Files.isDirectory(resolved)) {
                    return resolved;
                }
            }
        }
        return projectDir.resolve(defaultPath);
    }

    Set<JavaEeApi> scanSourceDirectory(Path sourceDir) throws IOException {
        Set<JavaEeApi> found = new LinkedHashSet<>();
        if (sourceDir == null || !Files.isDirectory(sourceDir)) {
            return found;
        }

        try (Stream<Path> walk = Files.walk(sourceDir)) {
            List<Path> javaFiles = walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .toList();
            for (Path javaFile : javaFiles) {
                scanJavaFile(javaFile, found);
                if (found.size() == REMOVED_JAVA_EE_APIS.size()) {
                    break;
                }
            }
        }
        return found;
    }

    private static void scanJavaFile(Path javaFile, Set<JavaEeApi> found) throws IOException {
        try (Stream<String> lines = Files.lines(javaFile)) {
            lines.forEach(line -> {
                Matcher matcher = JAVA_EE_IMPORT_PATTERN.matcher(line);
                if (matcher.find()) {
                    String pkg = matcher.group(1);
                    String subPkg = matcher.group(2);
                    // javax.annotation.processing is part of java.compiler and was not removed in Java 11
                    if ("javax.annotation".equals(pkg) && "processing".equals(subPkg)) {
                        return;
                    }
                    for (JavaEeApi api : REMOVED_JAVA_EE_APIS) {
                        if (api.packagePrefix().equals(pkg)) {
                            found.add(api);
                            break;
                        }
                    }
                }
            });
        }
    }

    private Model tryBuildEffectiveModel(UpgradeContext context, Path pomPath) {
        try {
            return buildEffectiveModel(context, pomPath);
        } catch (Exception e) {
            context.debug("Failed to build effective model for " + pomPath + ": " + e.getMessage());
            return null;
        }
    }

    private static boolean isDependencyDeclared(Element root, Model effectiveModel, JavaEeApi api) {
        if (hasDependencyInSection(root.childElement(DEPENDENCIES).orElse(null), api)) {
            return true;
        }
        if (effectiveModel != null && effectiveModel.getDependencies() != null) {
            for (Dependency dep : effectiveModel.getDependencies()) {
                if (api.matchesCoordinate(dep.getGroupId(), dep.getArtifactId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isDependencyManaged(Element root, Model effectiveModel, JavaEeApi api) {
        Element depMgmt = root.childElement(DEPENDENCY_MANAGEMENT).orElse(null);
        if (depMgmt != null
                && hasDependencyInSection(depMgmt.childElement(DEPENDENCIES).orElse(null), api)) {
            return true;
        }
        if (effectiveModel != null
                && effectiveModel.getDependencyManagement() != null
                && effectiveModel.getDependencyManagement().getDependencies() != null) {
            for (Dependency dep : effectiveModel.getDependencyManagement().getDependencies()) {
                if (api.matchesCoordinate(dep.getGroupId(), dep.getArtifactId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasDependencyInSection(Element dependenciesElement, JavaEeApi api) {
        if (dependenciesElement == null) {
            return false;
        }
        return dependenciesElement.childElements(DEPENDENCY).anyMatch(dep -> {
            String gid = dep.childTextTrimmed(GROUP_ID);
            String aid = dep.childTextTrimmed(ARTIFACT_ID);
            return api.matchesCoordinate(gid, aid);
        });
    }

    private static void addDependency(
            Element root, JavaEeApi api, boolean managed, boolean testOnly, UpgradeContext context) {
        Element dependenciesElement =
                root.childElement(DEPENDENCIES).orElseGet(() -> DomUtils.insertNewElement(DEPENDENCIES, root));

        String version = managed ? null : api.version();
        Element dep = DomUtils.createDependency(dependenciesElement, api.groupId(), api.artifactId(), version);
        if (testOnly) {
            DomUtils.insertContentElement(dep, SCOPE, "test");
        }

        context.warning("Source files import " + api.packagePrefix()
                + ".* which was removed from the JDK in Java 11 (JEP 320). Added "
                + api.groupId() + ":" + api.artifactId()
                + (version != null ? ":" + version : "")
                + (testOnly ? " (test scope)" : "") + ".");
    }
}
