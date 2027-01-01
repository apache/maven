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
package org.apache.maven.plugin.processor;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedOptions;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;
import javax.xml.stream.XMLStreamException;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.apache.maven.api.plugin.annotations.After;
import org.apache.maven.api.plugin.annotations.Execute;
import org.apache.maven.api.plugin.annotations.Mojo;
import org.apache.maven.api.plugin.annotations.Resolution;
import org.apache.maven.api.plugin.descriptor.AfterLink;
import org.apache.maven.api.plugin.descriptor.MojoDescriptor;
import org.apache.maven.api.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugin.descriptor.io.PluginDescriptorStaxReader;
import org.apache.maven.plugin.descriptor.io.PluginDescriptorStaxWriter;

/**
 * JSR 269 annotation processor that generates Maven plugin descriptors ({@code META-INF/maven/plugin.xml})
 * and DI factory classes at compile time from {@link Mojo @Mojo}-annotated classes.
 *
 * <p>Plugin coordinates are read from compiler {@code -A} options, typically provided by the
 * {@code maven-plugin-mixin}.
 *
 * @since 4.2.0
 */
@SupportedAnnotationTypes("org.apache.maven.api.plugin.annotations.Mojo")
@SupportedOptions({
    MojoDescriptorProcessor.OPT_GROUP_ID,
    MojoDescriptorProcessor.OPT_ARTIFACT_ID,
    MojoDescriptorProcessor.OPT_VERSION,
    MojoDescriptorProcessor.OPT_GOAL_PREFIX,
    MojoDescriptorProcessor.OPT_NAME,
    MojoDescriptorProcessor.OPT_BUILD_PLAN_CONTRIBUTOR
})
public class MojoDescriptorProcessor extends AbstractProcessor {

    static final String OPT_GROUP_ID = "maven.plugin.groupId";
    static final String OPT_ARTIFACT_ID = "maven.plugin.artifactId";
    static final String OPT_VERSION = "maven.plugin.version";
    static final String OPT_GOAL_PREFIX = "maven.plugin.goalPrefix";
    static final String OPT_NAME = "maven.plugin.name";
    static final String OPT_BUILD_PLAN_CONTRIBUTOR = "maven.plugin.buildPlanContributor";
    private static final String BUILD_PLAN_CONTRIBUTOR_FQN = "org.apache.maven.api.spi.BuildPlanContributor";

    private final Map<String, TypeElement> mojoElements = new LinkedHashMap<>();
    private final Map<String, TypeElement> contributorElements = new LinkedHashMap<>();
    private final Set<String> generatedFactoryNames = new LinkedHashSet<>();
    private String[] resolvedCoordinates;
    private boolean coordinateErrorEmitted = false;
    /** Guards against re-generating {@code HelpMojo.java} in subsequent processing rounds. */
    private boolean helpMojoGenerated = false;
    /** Guards against re-generating {@code plugin.xml} after HelpMojo triggers a new round. */
    private boolean pluginXmlGenerated = false;

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        for (TypeElement annotation : annotations) {
            for (Element element : roundEnv.getElementsAnnotatedWith(annotation)) {
                if (!(element instanceof TypeElement typeElement)) {
                    continue;
                }
                String fqn = typeElement.getQualifiedName().toString();
                if (generatedFactoryNames.contains(fqn)) {
                    continue;
                }
                if (typeElement.getKind() == ElementKind.INTERFACE) {
                    error("@Mojo must not be placed on an interface", element);
                    continue;
                }
                if (typeElement.getModifiers().contains(Modifier.ABSTRACT)) {
                    error("@Mojo must not be placed on an abstract class", element);
                    continue;
                }
                if (!mojoElements.containsKey(fqn)) {
                    mojoElements.put(fqn, typeElement);
                    String[] coords = resolveCoordinates();
                    if (coords != null) {
                        try {
                            generateFactory(typeElement, coords);
                        } catch (IOException e) {
                            error("Failed to generate factory for " + fqn, e);
                        }
                    }
                }
            }
        }
        if (!roundEnv.processingOver()) {
            scanForBuildPlanContributors(roundEnv);
        }
        // Generate HelpMojo eagerly (before processingOver) so that the next annotation-
        // processing round sees HelpMojoMojoFactory's @Named annotation and DiIndexProcessor
        // can index it before writing the DI index file in processingOver().
        if (!roundEnv.processingOver() && !mojoElements.isEmpty()) {
            String[] coords = resolveCoordinates();
            if (coords != null) {
                try {
                    generateHelpMojo(coords);
                } catch (IOException e) {
                    error("Failed to generate HelpMojo", e);
                }
            }
        }
        if (roundEnv.processingOver() && !mojoElements.isEmpty()) {
            String[] coords = resolveCoordinates();
            if (coords != null) {
                try {
                    writePluginXml(coords);
                } catch (IOException e) {
                    error("Failed to generate plugin.xml", e);
                }
            }
        }
        return false;
    }

    String[] resolveCoordinates() {
        if (resolvedCoordinates != null) {
            return resolvedCoordinates;
        }
        String groupId = getOption(OPT_GROUP_ID);
        String artifactId = getOption(OPT_ARTIFACT_ID);
        String version = getOption(OPT_VERSION);
        String goalPrefix = getOption(OPT_GOAL_PREFIX);
        String name = getOption(OPT_NAME);
        if (isBlank(goalPrefix)) {
            goalPrefix = deriveGoalPrefix(artifactId);
        }
        if (isBlank(name)) {
            name = artifactId;
        }
        if (isBlank(groupId) || isBlank(artifactId) || isBlank(version)) {
            if (!coordinateErrorEmitted) {
                coordinateErrorEmitted = true;
                error("Could not determine plugin coordinates. "
                        + "Supply -Amaven.plugin.groupId, -Amaven.plugin.artifactId and "
                        + "-Amaven.plugin.version via the maven-plugin-mixin.");
            }
            return null;
        }
        resolvedCoordinates = new String[] {groupId, artifactId, version, goalPrefix, name};
        return resolvedCoordinates;
    }

    private String getOption(String key) {
        return processingEnv.getOptions().get(key);
    }

    private void writePluginXml(String[] coords) throws IOException {
        if (pluginXmlGenerated) {
            return;
        }
        List<MojoDescriptor> mojos = new ArrayList<>();
        for (TypeElement mojoType : mojoElements.values()) {
            if (mojoType == null) {
                // null sentinel marks generated classes (e.g. HelpMojo) that have no TypeElement
                continue;
            }
            MojoDescriptor mojo = buildMojoDescriptor(mojoType);
            if (mojo != null) {
                mojos.add(mojo);
            }
        }
        mojos.add(buildHelpMojoDescriptor(coords));
        // Merge with existing plugin.xml for incremental compilation support:
        // keep mojos from a previous compilation that were not reprocessed in this round.
        Set<String> currentGoals = new LinkedHashSet<>();
        for (MojoDescriptor m : mojos) {
            currentGoals.add(m.getGoal());
        }
        try {
            var existing = processingEnv
                    .getFiler()
                    .getResource(StandardLocation.CLASS_OUTPUT, "", "META-INF/maven/plugin.xml");
            try (var r = existing.openReader(false)) {
                PluginDescriptor prev = new PluginDescriptorStaxReader().read(r);
                for (MojoDescriptor prevMojo : prev.getMojos()) {
                    if (!currentGoals.contains(prevMojo.getGoal())) {
                        mojos.add(prevMojo);
                    }
                }
            }
        } catch (Exception ex) {
            // No existing plugin.xml, read not supported, or parse error —
            // expected during clean builds and in test harnesses
        }
        String buildPlanContributor = resolveBuildPlanContributor();
        PluginDescriptor.Builder descriptorBuilder = PluginDescriptor.newBuilder(true)
                .name(coords[4])
                .groupId(coords[0])
                .artifactId(coords[1])
                .version(coords[2])
                .goalPrefix(coords[3])
                .mojos(mojos);
        if (buildPlanContributor != null) {
            descriptorBuilder.buildPlanContributor(buildPlanContributor);
        }
        PluginDescriptor descriptor = descriptorBuilder.build();
        try (Writer w = processingEnv
                .getFiler()
                .createResource(StandardLocation.CLASS_OUTPUT, "", "META-INF/maven/plugin.xml")
                .openWriter()) {
            PluginDescriptorStaxWriter writer = new PluginDescriptorStaxWriter();
            writer.setNamespace(
                    buildPlanContributor != null
                            ? "http://maven.apache.org/PLUGIN/2.1.0"
                            : "http://maven.apache.org/PLUGIN/2.0.0");
            writer.write(w, descriptor);
        } catch (XMLStreamException e) {
            throw new IOException("Failed to write plugin descriptor", e);
        }
        note("Generated META-INF/maven/plugin.xml with " + mojos.size() + " mojo(s)");
        pluginXmlGenerated = true;
    }

    private void scanForBuildPlanContributors(RoundEnvironment roundEnv) {
        TypeElement contributorInterface = processingEnv.getElementUtils().getTypeElement(BUILD_PLAN_CONTRIBUTOR_FQN);
        if (contributorInterface == null) {
            return;
        }
        TypeMirror contributorType = contributorInterface.asType();
        for (Element root : roundEnv.getRootElements()) {
            if (root instanceof TypeElement typeElement) {
                collectBuildPlanContributors(typeElement, contributorType);
            }
        }
    }

    private void collectBuildPlanContributors(TypeElement typeElement, TypeMirror contributorType) {
        if (typeElement.getKind() == ElementKind.CLASS
                && !typeElement.getModifiers().contains(Modifier.ABSTRACT)
                && processingEnv.getTypeUtils().isAssignable(typeElement.asType(), contributorType)) {
            String binaryName =
                    processingEnv.getElementUtils().getBinaryName(typeElement).toString();
            contributorElements.putIfAbsent(binaryName, typeElement);
        }
        for (Element enclosed : typeElement.getEnclosedElements()) {
            if (enclosed instanceof TypeElement nested) {
                collectBuildPlanContributors(nested, contributorType);
            }
        }
    }

    private String resolveBuildPlanContributor() {
        String explicit = getOption(OPT_BUILD_PLAN_CONTRIBUTOR);
        if (!isBlank(explicit)) {
            return explicit.trim();
        }
        if (contributorElements.size() > 1) {
            String names = String.join(", ", contributorElements.keySet());
            for (TypeElement te : contributorElements.values()) {
                error(
                        "Multiple BuildPlanContributor implementations found (" + names
                                + "); only one is allowed per plugin",
                        te);
            }
            return null;
        }
        return contributorElements.isEmpty()
                ? null
                : contributorElements.keySet().iterator().next();
    }

    /**
     * Builds a synthetic {@link MojoDescriptor} for the generated {@code HelpMojo}.
     * Since {@code HelpMojo} is generated by this processor, it cannot be built from a
     * {@code TypeElement}. We therefore add its descriptor synthetically so that {@code help}
     * is registered in {@code plugin.xml} and Maven can find the goal at runtime.
     */
    private MojoDescriptor buildHelpMojoDescriptor(String[] coords) {
        String pkg = mojoElements.values().stream()
                .filter(te -> te != null)
                .map(this::getPackageName)
                .findFirst()
                .orElse("");
        String impl = pkg.isEmpty() ? "HelpMojo" : pkg + ".HelpMojo";

        List<org.apache.maven.api.plugin.descriptor.Parameter> params = List.of(
                org.apache.maven.api.plugin.descriptor.Parameter.newBuilder(true)
                        .name("detail")
                        .type("boolean")
                        .expression("${detail}")
                        .defaultValue("false")
                        .description("If true, display all settable properties for each goal.")
                        .build(),
                org.apache.maven.api.plugin.descriptor.Parameter.newBuilder(true)
                        .name("goal")
                        .type("java.lang.String")
                        .expression("${goal}")
                        .description(
                                "The name of the goal for which to show help. If unspecified, all goals will be displayed.")
                        .build(),
                org.apache.maven.api.plugin.descriptor.Parameter.newBuilder(true)
                        .name("indentSize")
                        .type("int")
                        .expression("${indentSize}")
                        .defaultValue("2")
                        .description("The number of spaces per indentation level, should be positive.")
                        .build());

        return MojoDescriptor.newBuilder(true)
                .goal("help")
                .implementation(impl)
                .projectRequired(false)
                .description("Display help information on " + coords[1] + ". Call mvn " + coords[3]
                        + ":help -Ddetail=true -Dgoal=<goal-name> to display parameter details.")
                .parameters(params)
                .build();
    }

    private MojoDescriptor buildMojoDescriptor(TypeElement mojoType) {
        Mojo mojoAnn = mojoType.getAnnotation(Mojo.class);
        if (mojoAnn == null || mojoAnn.name().isEmpty()) {
            if (mojoAnn != null) {
                error("@Mojo.name() must not be empty", mojoType);
            }
            return null;
        }
        JavadocInfo doc = parseJavadoc(processingEnv.getElementUtils().getDocComment(mojoType));
        MojoDescriptor.Builder b = MojoDescriptor.newBuilder(true)
                .goal(mojoAnn.name())
                .implementation(
                        processingEnv.getElementUtils().getBinaryName(mojoType).toString())
                .projectRequired(mojoAnn.projectRequired())
                .onlineRequired(mojoAnn.onlineRequired())
                .aggregator(mojoAnn.aggregator());
        set(b::phase, mojoAnn.defaultPhase());
        set(b::configurator, mojoAnn.configurator());
        set(b::dependencyResolution, mojoAnn.dependencyResolutionPathScopes());
        if (mojoAnn.dependencyCollection()) {
            b.dependencyCollection("true");
        }
        set(b::description, doc.description);
        set(b::since, doc.since);
        set(b::deprecated, doc.deprecated);
        Execute exec = mojoType.getAnnotation(Execute.class);
        if (exec != null) {
            set(b::executePhase, exec.phase());
            set(b::executeGoal, exec.goal());
            set(b::executeLifecycle, exec.lifecycle());
        }
        b.parameters(collectParameters(mojoType));
        b.resolutions(collectResolutions(mojoType));
        b.afterLinks(collectAfterLinks(mojoType));
        return b.build();
    }

    private List<org.apache.maven.api.plugin.descriptor.Parameter> collectParameters(TypeElement mojoType) {
        List<org.apache.maven.api.plugin.descriptor.Parameter> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TypeElement cur = mojoType; cur != null && !isObject(cur); cur = superType(cur)) {
            for (Element enclosed : cur.getEnclosedElements()) {
                if (enclosed.getKind() != ElementKind.FIELD && enclosed.getKind() != ElementKind.METHOD) {
                    continue;
                }
                org.apache.maven.api.plugin.annotations.Parameter ann =
                        enclosed.getAnnotation(org.apache.maven.api.plugin.annotations.Parameter.class);
                if (ann == null) {
                    continue;
                }
                String name;
                if (!ann.name().isEmpty()) {
                    name = ann.name();
                } else if (enclosed.getKind() == ElementKind.METHOD) {
                    name = deriveParameterName(enclosed.getSimpleName().toString());
                } else {
                    name = enclosed.getSimpleName().toString();
                }
                if (!seen.add(name)) {
                    continue;
                }
                TypeMirror rawType;
                if (enclosed.getKind() == ElementKind.FIELD) {
                    rawType = enclosed.asType();
                } else {
                    ExecutableElement method = (ExecutableElement) enclosed;
                    rawType = method.getParameters().isEmpty()
                            ? method.getReturnType()
                            : method.getParameters().get(0).asType();
                }
                String type = processingEnv.getTypeUtils().erasure(rawType).toString();
                String expression = ann.property();
                if (!expression.isEmpty() && !expression.startsWith("${")) {
                    expression = "${" + expression + "}";
                }
                JavadocInfo doc = parseJavadoc(processingEnv.getElementUtils().getDocComment(enclosed));
                org.apache.maven.api.plugin.descriptor.Parameter.Builder pb =
                        org.apache.maven.api.plugin.descriptor.Parameter.newBuilder(true)
                                .name(name)
                                .type(type)
                                .required(ann.required())
                                .editable(!ann.readonly());
                set(pb::alias, ann.alias());
                set(pb::expression, expression);
                set(pb::defaultValue, ann.defaultValue());
                set(pb::description, doc.description);
                set(pb::since, doc.since);
                set(pb::deprecated, doc.deprecated);
                result.add(pb.build());
            }
        }
        return result;
    }

    private List<org.apache.maven.api.plugin.descriptor.Resolution> collectResolutions(TypeElement mojoType) {
        List<org.apache.maven.api.plugin.descriptor.Resolution> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TypeElement cur = mojoType; cur != null && !isObject(cur); cur = superType(cur)) {
            for (Element enclosed : cur.getEnclosedElements()) {
                if (enclosed.getKind() != ElementKind.FIELD) {
                    continue;
                }
                Resolution ann = enclosed.getAnnotation(Resolution.class);
                if (ann == null) {
                    continue;
                }
                String fieldName = enclosed.getSimpleName().toString();
                if (!seen.add(fieldName)) {
                    continue;
                }
                org.apache.maven.api.plugin.descriptor.Resolution.Builder rb =
                        org.apache.maven.api.plugin.descriptor.Resolution.newBuilder(true)
                                .field(fieldName);
                set(rb::pathScope, ann.pathScope());
                set(rb::requestType, ann.requestType());
                result.add(rb.build());
            }
        }
        return result;
    }

    private List<AfterLink> collectAfterLinks(TypeElement mojoType) {
        After[] afters = mojoType.getAnnotationsByType(After.class);
        if (afters.length == 0) {
            return List.of();
        }
        List<AfterLink> result = new ArrayList<>(afters.length);
        for (After a : afters) {
            AfterLink.Builder ab =
                    AfterLink.newBuilder(true).phase(a.phase()).type(a.type().name());
            set(ab::scope, a.scope());
            result.add(ab.build());
        }
        return result;
    }

    private void generateFactory(TypeElement mojoType, String[] coords) throws IOException {
        Mojo mojoAnn = mojoType.getAnnotation(Mojo.class);
        if (mojoAnn == null || mojoAnn.name().isEmpty()) {
            return;
        }
        String fqn = mojoType.getQualifiedName().toString();
        String pkg = getPackageName(mojoType);
        String simpleName = mojoType.getSimpleName().toString();
        // For nested classes, compute the relative class name within the package (e.g. "Mojos.TouchMojo")
        String relativeClassName = pkg.isEmpty() ? fqn : fqn.substring(pkg.length() + 1);
        String factoryName = simpleName + "MojoFactory";
        String factoryFqn = pkg.isEmpty() ? factoryName : pkg + "." + factoryName;
        String roleHint = coords[0] + ":" + coords[1] + ":" + coords[2] + ":" + mojoAnn.name();

        List<ExecutableElement> ctors = mojoType.getEnclosedElements().stream()
                .filter(e -> e.getKind() == ElementKind.CONSTRUCTOR)
                .map(ExecutableElement.class::cast)
                .filter(c -> !c.getModifiers().contains(Modifier.PRIVATE))
                .toList();

        try (PrintWriter pw = new PrintWriter(
                processingEnv.getFiler().createSourceFile(factoryFqn, mojoType).openWriter())) {
            if (!pkg.isEmpty()) {
                pw.println("package " + pkg + ";");
                pw.println();
            }
            pw.println("@org.apache.maven.api.di.Named(\"" + roleHint + "\")");
            pw.println("public class " + factoryName + " extends " + relativeClassName + " {");
            for (ExecutableElement ctor : ctors) {
                if (ctor.getParameters().isEmpty()) {
                    continue;
                }
                pw.print("    public " + factoryName + "(");
                StringBuilder args = new StringBuilder();
                for (int i = 0; i < ctor.getParameters().size(); i++) {
                    VariableElement p = ctor.getParameters().get(i);
                    if (i > 0) {
                        pw.print(", ");
                        args.append(", ");
                    }
                    pw.print(p.asType() + " " + p.getSimpleName());
                    args.append(p.getSimpleName());
                }
                List<? extends TypeMirror> thrown = ctor.getThrownTypes();
                if (!thrown.isEmpty()) {
                    pw.print(") throws ");
                    pw.print(thrown.stream()
                            .map(Object::toString)
                            .reduce((a, b) -> a + ", " + b)
                            .orElse(""));
                    pw.println(" { super(" + args + "); }");
                } else {
                    pw.println(") { super(" + args + "); }");
                }
            }
            pw.println("}");
        }
        generatedFactoryNames.add(factoryFqn);
        note("Generated factory " + factoryFqn);
    }

    // @formatter:off
    private static final String HELP_MOJO_TEMPLATE = """
            %1$simport org.apache.maven.api.Session;
            import org.apache.maven.api.di.Inject;
            import org.apache.maven.api.plugin.Log;
            import org.apache.maven.api.plugin.MojoException;
            import org.apache.maven.api.plugin.annotations.Mojo;
            import org.apache.maven.api.plugin.annotations.Parameter;
            import org.apache.maven.api.plugin.descriptor.MojoDescriptor;
            import org.apache.maven.api.plugin.descriptor.PluginDescriptor;
            import org.apache.maven.api.services.MessageBuilder;
            import org.apache.maven.api.services.MessageBuilderFactory;
            import org.apache.maven.api.services.xml.PluginXmlFactory;
            import org.apache.maven.api.services.xml.XmlReaderException;
            import java.io.IOException;
            import java.io.InputStream;
            import java.util.List;

            /**
             * Display help information on %2$s.<br>
             * Call <code>mvn %3$s:help -Ddetail=true -Dgoal=&lt;goal-name&gt;</code>
             * to display parameter details.
             *
             * @since %4$s
             */
            @Mojo(name = "help", projectRequired = false)
            public class HelpMojo implements org.apache.maven.api.plugin.Mojo {

                @Inject
                private Session session;

                @Inject
                private Log logger;

                /** If {@code true}, display all settable properties for each goal. */
                @Parameter(property = "detail", defaultValue = "false")
                private boolean detail;

                /** The name of the goal for which to show help. If unspecified, all goals will be displayed. */
                @Parameter(property = "goal")
                private String goal;

                /** The number of spaces per indentation level, should be positive. */
                @Parameter(property = "indentSize", defaultValue = "2")
                private int indentSize;

                private static final String PLUGIN_XML_PATH = "/META-INF/maven/plugin.xml";

                @Override
                public void execute() throws MojoException {
                    if (indentSize <= 0) {
                        logger.warn("The parameter 'indentSize' should be positive, using '2' as default.");
                        indentSize = 2;
                    }
                    MessageBuilderFactory mbf = session.getService(MessageBuilderFactory.class);
                    int lineLength = mbf.getTerminalWidth();
                    if (lineLength <= 0) {
                        lineLength = 80;
                    }
                    PluginDescriptor descriptor = loadDescriptor();
                    MessageBuilder mb = mbf.builder();
                    String name = descriptor.getName();
                    String ver = descriptor.getVersion();
                    String id = descriptor.getGroupId() + ":" + descriptor.getArtifactId() + ":" + ver;
                    String title = (name != null && !name.isEmpty() && !name.contains(id))
                            ? name + " " + ver : (name != null && !name.isEmpty() ? name : id);
                    mb.strong(title).newline();
                    if (descriptor.getDescription() != null) {
                        appendWrapped(mb, descriptor.getDescription(), 1, lineLength);
                    }
                    mb.newline();
                    List<MojoDescriptor> mojos = descriptor.getMojos();
                    if (goal == null || goal.isEmpty()) {
                        mb.a("This plugin has ").strong(String.valueOf(mojos.size()))
                                .a(mojos.size() > 1 ? " goals:" : " goal:").newline();
                        mb.newline();
                    }
                    for (MojoDescriptor mojo : mojos) {
                        writeGoal(mb, descriptor.getGoalPrefix(), mojo, lineLength);
                    }
                    if (logger.isInfoEnabled()) {
                        logger.info(mb.build());
                    }
                }

                private PluginDescriptor loadDescriptor() throws MojoException {
                    try (InputStream is = getClass().getResourceAsStream(PLUGIN_XML_PATH)) {
                        if (is == null) {
                            throw new MojoException("Could not find plugin descriptor at " + PLUGIN_XML_PATH);
                        }
                        return session.getService(PluginXmlFactory.class).read(is);
                    } catch (IOException | XmlReaderException e) {
                        throw new MojoException("Failed to parse " + PLUGIN_XML_PATH + ": " + e.getMessage(), e);
                    }
                }

                private void writeGoal(MessageBuilder mb, String gp, MojoDescriptor mojo, int lineLength) {
                    if (goal != null && !goal.isEmpty() && !goal.equals(mojo.getGoal())) {
                        return;
                    }
                    mb.mojo(gp + ":" + mojo.getGoal()).newline();
                    if (mojo.getDeprecated() != null && !mojo.getDeprecated().isEmpty()) {
                        mb.a(indent(1)).warning("Deprecated.").a(" ").a(mojo.getDeprecated()).newline();
                        if (detail && mojo.getDescription() != null) {
                            mb.newline();
                            appendWrapped(mb, mojo.getDescription(), 1, lineLength);
                        }
                    } else if (mojo.getDescription() != null) {
                        appendWrapped(mb, mojo.getDescription(), 1, lineLength);
                    }
                    mb.newline();
                    if (detail) {
                        List<org.apache.maven.api.plugin.descriptor.Parameter> params = mojo.getParameters()
                                .stream()
                                .filter(org.apache.maven.api.plugin.descriptor.Parameter::isEditable)
                                .toList();
                        if (!params.isEmpty()) {
                            mb.a(indent(1)).strong("Available parameters:").newline();
                            mb.newline();
                            params.forEach(p -> writeParameter(mb, p, lineLength));
                        }
                    }
                }

                private void writeParameter(
                        MessageBuilder mb, org.apache.maven.api.plugin.descriptor.Parameter p, int lineLength) {
                    String suffix = (p.getDefaultValue() != null && !p.getDefaultValue().isEmpty())
                            ? " (Default: " + p.getDefaultValue() + ")" : "";
                    mb.a(indent(2)).strong(p.getName()).a(suffix).newline();
                    if (p.getDeprecated() != null && !p.getDeprecated().isEmpty()) {
                        mb.a(indent(3)).warning("Deprecated.").a(" ").a(p.getDeprecated()).newline();
                        mb.newline();
                    }
                    if (p.getDescription() != null && !p.getDescription().isEmpty()) {
                        appendWrapped(mb, p.getDescription(), 3, lineLength);
                    }
                    if (p.isRequired()) {
                        mb.a(indent(3)).a("Required: ").strong("Yes").newline();
                    }
                    String expression = p.getExpression();
                    if (expression != null && !expression.isEmpty()
                            && expression.startsWith("${") && expression.endsWith("}")
                            && !expression.substring(2).contains("${")) {
                        mb.a(indent(3)).a("User property: ")
                                .info(expression.substring(2, expression.length() - 1)).newline();
                    }
                    mb.newline();
                }

                private String indent(int level) {
                    return " ".repeat(level * indentSize);
                }

                private void appendWrapped(MessageBuilder mb, String text, int indent, int lineLength) {
                    String pad = indent(indent);
                    for (String rawLine : text.split("(\\r\\n)|(\\r)|(\\n)")) {
                        // strip basic HTML tags and entities from javadoc descriptions
                        String plain = rawLine
                                .replaceAll("<[^>]+>", "")
                                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
                                .replace("&nbsp;", " ").replace('\\u00A0', ' ').trim();
                        if (plain.isEmpty()) {
                            mb.newline();
                            continue;
                        }
                        StringBuilder line = new StringBuilder(pad);
                        for (String token : plain.split(" +")) {
                            if (line.length() > pad.length() && line.length() + token.length() + 1 > lineLength) {
                                mb.a(line).newline();
                                line = new StringBuilder(pad);
                            } else if (line.length() > pad.length()) {
                                line.append(' ');
                            }
                            line.append(token);
                        }
                        if (line.length() > pad.length()) {
                            mb.a(line).newline();
                        }
                    }
                }
            }
            """;
    // @formatter:on

    private void generateHelpMojo(String[] coords) throws IOException {
        // Use the first discovered mojo's package for the generated HelpMojo.
        String pkg = mojoElements.values().stream()
                .filter(te -> te != null)
                .map(this::getPackageName)
                .findFirst()
                .orElse("");

        String helpFqn = pkg.isEmpty() ? "HelpMojo" : pkg + ".HelpMojo";
        // Idempotency guard: JSR 269 fires a final round with processingOver()==true
        // even when no new files were generated; without this guard, createSourceFile()
        // would throw FilerException on the second call.
        if (helpMojoGenerated) {
            return;
        }

        String packageDecl = pkg.isEmpty() ? "" : "package " + pkg + ";\n\n";
        String source = HELP_MOJO_TEMPLATE.formatted(packageDecl, coords[1], coords[3], coords[2]);

        try (Writer w = processingEnv.getFiler().createSourceFile(helpFqn).openWriter()) {
            w.write(source);
        }
        helpMojoGenerated = true;
        note("Generated " + helpFqn);

        // Mark HelpMojo as known so that if Round 2 (triggered by this new source file)
        // presents HelpMojo's @Mojo annotation, the process() loop treats it as already
        // processed and does not try to call generateFactory() on it again.
        // We use a sentinel null value since we have no TypeElement for a generated class.
        mojoElements.put(helpFqn, null);

        // Generate HelpMojoMojoFactory in the same round so DiIndexProcessor picks up its
        // @Named annotation in the follow-up round (Round 2) before writing the DI index.
        generateHelpMojoFactory(pkg, coords);
    }

    private void generateHelpMojoFactory(String pkg, String[] coords) throws IOException {
        String roleHint = coords[0] + ":" + coords[1] + ":" + coords[2] + ":help";
        String factoryName = "HelpMojoMojoFactory";
        String factoryFqn = pkg.isEmpty() ? factoryName : pkg + "." + factoryName;

        try (PrintWriter pw = new PrintWriter(
                processingEnv.getFiler().createSourceFile(factoryFqn).openWriter())) {
            if (!pkg.isEmpty()) {
                pw.println("package " + pkg + ";");
                pw.println();
            }
            pw.println("@org.apache.maven.api.di.Named(\"" + roleHint + "\")");
            pw.println("public class " + factoryName + " extends HelpMojo {");
            pw.println("}");
        }
        generatedFactoryNames.add(factoryFqn);
        note("Generated factory " + factoryFqn);
    }

    static JavadocInfo parseJavadoc(String raw) {
        if (raw == null || raw.isBlank()) {
            return new JavadocInfo(null, null, null);
        }
        String[] parts = raw.split(
                "(?m)^\\s*@(?=param|return|throws|exception|since|deprecated|see|author|version|serial|serialField|serialData)\\b");
        String body = parts[0].replaceAll("\\{@\\w+\\s+([^}]*)}", "$1")
                .replaceAll("<[^>]+>", "")
                .strip()
                .replaceAll("\\s+", " ");
        String since = null, deprecated = null;
        for (int i = 1; i < parts.length; i++) {
            String tag = parts[i].trim();
            if (tag.startsWith("since")) {
                since = tag.substring(5).trim().replaceAll("\\s+", " ");
            } else if (tag.startsWith("deprecated")) {
                deprecated = tag.substring(10).trim().replaceAll("\\s+", " ");
            }
        }
        return new JavadocInfo(body.isEmpty() ? null : body, since, deprecated);
    }

    private TypeElement superType(TypeElement te) {
        TypeMirror sup = te.getSuperclass();
        return sup.getKind() != TypeKind.NONE
                        && sup instanceof DeclaredType dt
                        && dt.asElement() instanceof TypeElement st
                        && !isObject(st)
                ? st
                : null;
    }

    private static boolean isObject(TypeElement te) {
        return "java.lang.Object".equals(te.getQualifiedName().toString());
    }

    static String deriveGoalPrefix(String artifactId) {
        if (artifactId == null || artifactId.isEmpty()) {
            return "";
        }
        String s = artifactId;
        if (s.startsWith("maven-")) {
            s = s.substring(6);
        }
        if (s.endsWith("-maven-plugin")) {
            s = s.substring(0, s.length() - 13);
        } else if (s.endsWith("-plugin")) {
            s = s.substring(0, s.length() - 7);
        }
        return s;
    }

    private static void set(Consumer<String> setter, String value) {
        if (value != null && !value.isEmpty()) {
            setter.accept(value);
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isEmpty();
    }

    /**
     * Returns the package name for the given type element, using the annotation
     * processing API to correctly handle nested classes.
     */
    private String getPackageName(TypeElement typeElement) {
        return processingEnv
                .getElementUtils()
                .getPackageOf(typeElement)
                .getQualifiedName()
                .toString();
    }

    /**
     * Derives a parameter name from a getter/setter method name by stripping the
     * "set"/"get"/"is" prefix and decapitalizing, following JavaBeans conventions.
     */
    static String deriveParameterName(String methodName) {
        String stripped = methodName;
        if (methodName.startsWith("set") && methodName.length() > 3) {
            stripped = methodName.substring(3);
        } else if (methodName.startsWith("get") && methodName.length() > 3) {
            stripped = methodName.substring(3);
        } else if (methodName.startsWith("is") && methodName.length() > 2) {
            stripped = methodName.substring(2);
        }
        return decapitalize(stripped);
    }

    /**
     * Decapitalizes a name following JavaBeans conventions: if the first two characters
     * are both uppercase, the name is returned unchanged (e.g. "URL" stays "URL").
     */
    static String decapitalize(String name) {
        if (name == null || name.isEmpty()) {
            return name;
        }
        if (name.length() > 1 && Character.isUpperCase(name.charAt(1)) && Character.isUpperCase(name.charAt(0))) {
            return name;
        }
        return Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private void note(String msg) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.NOTE, msg);
    }

    private void error(String msg) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, msg);
    }

    private void error(String msg, Element element) {
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, msg, element);
    }

    private void error(String msg, Exception e) {
        StringWriter sw = new StringWriter();
        e.printStackTrace(new PrintWriter(sw));
        error(msg + "\n" + e.getClass().getName() + ": " + e.getMessage() + "\n" + sw);
    }

    record JavadocInfo(String description, String since, String deprecated) {}
}
