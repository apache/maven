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
package org.apache.maven.testing.plugin;

import javax.xml.stream.XMLStreamException;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.apache.maven.api.MojoExecution;
import org.apache.maven.api.Project;
import org.apache.maven.api.Session;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Priority;
import org.apache.maven.api.di.Provides;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.logging.Logger;
import org.apache.maven.api.logging.LoggerManager;
import org.apache.maven.api.model.Build;
import org.apache.maven.api.model.ConfigurationContainer;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.model.Plugin;
import org.apache.maven.api.model.PluginManagement;
import org.apache.maven.api.model.Source;
import org.apache.maven.api.plugin.Log;
import org.apache.maven.api.plugin.Mojo;
import org.apache.maven.api.plugin.descriptor.MojoDescriptor;
import org.apache.maven.api.plugin.descriptor.Parameter;
import org.apache.maven.api.plugin.descriptor.PluginDescriptor;
import org.apache.maven.api.services.ArtifactDeployer;
import org.apache.maven.api.services.ArtifactFactory;
import org.apache.maven.api.services.ArtifactInstaller;
import org.apache.maven.api.services.ArtifactManager;
import org.apache.maven.api.services.LocalRepositoryManager;
import org.apache.maven.api.services.MavenException;
import org.apache.maven.api.services.ProjectBuilder;
import org.apache.maven.api.services.ProjectManager;
import org.apache.maven.api.services.RepositoryFactory;
import org.apache.maven.api.services.VersionParser;
import org.apache.maven.api.services.xml.ModelXmlFactory;
import org.apache.maven.api.xml.XmlNode;
import org.apache.maven.api.xml.XmlService;
import org.apache.maven.di.Injector;
import org.apache.maven.di.Key;
import org.apache.maven.di.impl.DIException;
import org.apache.maven.impl.InternalSession;
import org.apache.maven.impl.model.DefaultModelPathTranslator;
import org.apache.maven.lifecycle.internal.MojoDescriptorCreator;
import org.apache.maven.model.v4.MavenMerger;
import org.apache.maven.model.v4.MavenStaxReader;
import org.apache.maven.plugin.PluginParameterExpressionEvaluatorV4;
import org.apache.maven.plugin.descriptor.io.PluginDescriptorStaxReader;
import org.apache.maven.plugin.internal.MojoExpressionEvaluator;
import org.apache.maven.plugin.internal.V4MojoConfigurator;
import org.apache.maven.testing.di.MavenDIExtension;
import org.apache.maven.testing.plugin.stubs.MojoExecutionStub;
import org.apache.maven.testing.plugin.stubs.PluginStub;
import org.apache.maven.testing.plugin.stubs.ProducedArtifactStub;
import org.apache.maven.testing.plugin.stubs.ProjectStub;
import org.apache.maven.testing.plugin.stubs.RepositorySystemSupplier;
import org.apache.maven.testing.plugin.stubs.SessionMock;
import org.apache.maven.utils.StringInterpolator;
import org.apache.maven.utils.StringInterpolatorException;
import org.eclipse.aether.RepositorySystem;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.platform.commons.support.AnnotationSupport;

import static java.util.Objects.requireNonNull;

/**
 * JUnit Jupiter extension that provides support for testing Maven plugins (Mojos).
 * This extension handles the lifecycle of Mojo instances in tests, including instantiation,
 * configuration, and dependency injection.
 *
 * <p>The extension is automatically registered when using the {@link MojoTest} annotation
 * on a test class. It provides the following features:</p>
 * <ul>
 *   <li>Automatic Mojo instantiation based on {@link InjectMojo} annotations</li>
 *   <li>Parameter injection using {@link MojoParameter} annotations</li>
 *   <li>POM configuration handling</li>
 *   <li>Project stub creation and configuration</li>
 *   <li>Maven session and build context setup</li>
 *   <li>Component dependency injection</li>
 * </ul>
 *
 * <p>Example usage in a test class:</p>
 * <pre>
 * {@code
 * @MojoTest
 * class MyMojoTest {
 *     @Test
 *     @InjectMojo(goal = "my-goal")
 *     @MojoParameter(name = "outputDirectory", value = "${project.build.directory}/generated")
 *     void testMojoExecution(MyMojo mojo) throws Exception {
 *         mojo.execute();
 *         // verify execution results
 *     }
 * }
 * }
 * </pre>
 *
 * <p>The extension supports two main injection scenarios:</p>
 * <ol>
 *   <li>Method parameter injection: Mojo instances can be injected as test method parameters</li>
 *   <li>Field injection: Components can be injected into test class fields using {@code @Inject}</li>
 * </ol>
 *
 * <p>For custom POM configurations, you can specify a POM file using the {@link InjectMojo#pom()}
 * attribute. The extension will merge this configuration with default test project settings.</p>
 *
 * <p>Base directory handling:</p>
 * <ul>
 *   <li>Plugin basedir: The directory containing the plugin project</li>
 *   <li>Test basedir: The directory containing test resources, configurable via {@link Basedir}</li>
 * </ul>
 *
 * @see MojoTest
 * @see InjectMojo
 * @see MojoParameter
 * @see Basedir
 * @since 4.0.0
 */
public class MojoExtension extends MavenDIExtension implements ParameterResolver, BeforeEachCallback {

    private static final ExtensionContext.Namespace MOJO_EXTENSION =
            ExtensionContext.Namespace.create("mojo-extension");

    private static final String BASEDIR_KEY = "basedir";

    private static final StringInterpolator INTERPOLATOR = new StringInterpolator();

    private static final String POM_KEY = "pom";

    /**
     * Gets the identifier for the current test method.
     * The format is "TestClassName-testMethodName".
     *
     * @return the test identifier
     */
    public static String getTestId() {
        ExtensionContext context =
                getContext().orElseThrow(() -> new IllegalStateException("ExtensionContext must not be null"));
        return context.getRequiredTestClass().getSimpleName() + "-"
                + context.getRequiredTestMethod().getName();
    }

    /**
     * Gets the base directory for test resources.
     * If not explicitly set via {@link Basedir}, returns the plugin base directory.
     *
     * @return the base directory path
     * @throws NullPointerException if neither basedir nor plugin basedir is set
     */
    public static String getBasedir() {
        String basedir = getContext()
                .map(context -> context.getStore(MOJO_EXTENSION).get(BASEDIR_KEY, String.class))
                .orElse(null);
        return requireNonNull(basedir != null ? basedir : MavenDIExtension.getBasedir());
    }

    /**
     * Gets the base directory of the plugin being tested.
     *
     * @return the plugin base directory path
     * @throws NullPointerException if plugin basedir is not set
     */
    public static String getPluginBasedir() {
        return MavenDIExtension.getBasedir();
    }

    /**
     * Determines if this extension can resolve the given parameter.
     * Returns true if the parameter is annotated with {@link InjectMojo} or
     * if its declaring method is annotated with {@link InjectMojo}.
     *
     * @param parameterContext the context for the parameter being resolved
     * @param extensionContext the current extension context
     * @return true if this extension can resolve the parameter
     */
    @Override
    public boolean supportsParameter(ParameterContext parameterContext, ExtensionContext extensionContext)
            throws ParameterResolutionException {
        return parameterContext.isAnnotated(InjectMojo.class)
                || parameterContext.getDeclaringExecutable().isAnnotationPresent(InjectMojo.class);
    }

    @Override
    public Object resolveParameter(ParameterContext parameterContext, ExtensionContext extensionContext)
            throws ParameterResolutionException {
        try {
            Class<?> holder = parameterContext.getTarget().orElseThrow().getClass();
            PluginDescriptor descriptor =
                    extensionContext.getStore(MOJO_EXTENSION).get(PluginDescriptor.class, PluginDescriptor.class);
            Model model = extensionContext.getStore(MOJO_EXTENSION).get(Model.class, Model.class);
            InjectMojo parameterInjectMojo =
                    parameterContext.getAnnotatedElement().getAnnotation(InjectMojo.class);
            String goal;
            if (parameterInjectMojo != null) {
                String pom = parameterInjectMojo.pom();
                String appliedPom = extensionContext.getStore(MOJO_EXTENSION).get(POM_KEY, String.class);
                if (pom != null && !pom.isEmpty() && !Objects.equals(pom, appliedPom)) {
                    try (Reader r = openPomUrl(holder, pom, new Path[1])) {
                        Model localModel = new MavenStaxReader().read(r);
                        model = new MavenMerger().merge(localModel, model, false, null);
                        model = new DefaultModelPathTranslator()
                                .alignToBaseDirectory(model, Path.of(getBasedir()), null);
                    }
                }
                goal = parameterInjectMojo.goal();
            } else {
                InjectMojo methodInjectMojo = AnnotationSupport.findAnnotation(
                                parameterContext.getDeclaringExecutable(), InjectMojo.class)
                        .orElse(null);
                if (methodInjectMojo != null) {
                    goal = methodInjectMojo.goal();
                } else {
                    goal = getGoalFromMojoImplementationClass(
                            parameterContext.getParameter().getType());
                }
            }

            // the enclosing classes (outermost first) and the test class, then the method, then the parameter:
            // a more specific annotation replaces a less specific one with the same name
            List<AnnotatedElement> sources = new ArrayList<>(extensionContext.getEnclosingTestClasses());
            extensionContext.getTestClass().ifPresent(sources::add);
            sources.add(parameterContext.getDeclaringExecutable());
            sources.add(parameterContext.getAnnotatedElement());
            Map<String, MojoParameter> mojoParametersByName = new LinkedHashMap<>();
            for (AnnotatedElement ae : sources) {
                for (MojoParameter mp : AnnotationSupport.findRepeatableAnnotations(ae, MojoParameter.class)) {
                    mojoParametersByName.remove(mp.name());
                    mojoParametersByName.put(mp.name(), mp);
                }
            }
            Collection<MojoParameter> mojoParameters = mojoParametersByName.values();
            String[] coord = mojoCoordinates(goal);

            XmlNode pluginConfiguration = pluginConfiguration(model, coord[0], coord[1]);
            List<XmlNode> children = mojoParameters.stream()
                    .map(mp -> {
                        String value = mp.value();
                        if (!mp.xml()) {
                            // Treat as plain text - escape XML special characters
                            value = value.replace("&", "&amp;")
                                    .replace("<", "&lt;")
                                    .replace(">", "&gt;")
                                    .replace("\"", "&quot;")
                                    .replace("'", "&apos;");
                        }
                        String s = '<' + mp.name() + '>' + value + "</" + mp.name() + '>';
                        try {
                            return XmlService.read(new StringReader(s));
                        } catch (XMLStreamException e) {
                            throw new MavenException("Unable to parse xml: " + e + System.lineSeparator() + s, e);
                        }
                    })
                    .collect(Collectors.toList());
            XmlNode config = XmlNode.newInstance("configuration", null, null, children, null);
            pluginConfiguration = XmlService.merge(config, pluginConfiguration);

            // load default config
            // pluginkey = groupId : artifactId : version : goal
            Mojo mojo = lookup(Mojo.class, coord[0] + ":" + coord[1] + ":" + coord[2] + ":" + coord[3]);
            for (MojoDescriptor mojoDescriptor : descriptor.getMojos()) {
                if (Objects.equals(mojoDescriptor.getGoal(), coord[3])) {
                    if (pluginConfiguration != null) {
                        pluginConfiguration = finalizeConfig(pluginConfiguration, mojoDescriptor);
                    }
                }
            }

            Session session = getInjector().getInstance(Session.class);
            Project project = getInjector().getInstance(Project.class);
            MojoExecution mojoExecution = getInjector().getInstance(MojoExecution.class);
            MojoExpressionEvaluator evaluator = new WrapEvaluator(
                    getInjector(), new PluginParameterExpressionEvaluatorV4(session, project, mojoExecution));

            new V4MojoConfigurator(evaluator, mojo.getClass().getClassLoader(), null)
                    .configure(mojo, pluginConfiguration);
            return mojo;
        } catch (Exception e) {
            throw new ParameterResolutionException("Unable to resolve mojo", e);
        }
    }

    /**
     * Returns the configuration of the given plugin from {@code build/plugins}, merged over the one from
     * {@code build/pluginManagement/plugins}, as Maven applies it. Returns an empty node if neither configures it.
     */
    private static XmlNode pluginConfiguration(Model model, String groupId, String artifactId) {
        Build build = model.getBuild();
        XmlNode direct = findPluginConfiguration(build.getPlugins(), groupId, artifactId);
        PluginManagement pluginManagement = build.getPluginManagement();
        XmlNode managed = pluginManagement != null
                ? findPluginConfiguration(pluginManagement.getPlugins(), groupId, artifactId)
                : null;
        if (direct != null && managed != null) {
            return XmlService.merge(direct, managed);
        }
        if (direct != null) {
            return direct;
        }
        return managed != null ? managed : XmlNode.newInstance("config");
    }

    private static XmlNode findPluginConfiguration(List<Plugin> plugins, String groupId, String artifactId) {
        return plugins.stream()
                .filter(p -> Objects.equals(p.getGroupId(), groupId) && Objects.equals(p.getArtifactId(), artifactId))
                .findFirst()
                .map(ConfigurationContainer::getConfiguration)
                .orElse(null);
    }

    /**
     * The @Mojo annotation is only retained in the class file, not at runtime,
     * so we need to actually read the class file with ASM to find the annotation and
     * the goal.
     */
    private static String getGoalFromMojoImplementationClass(Class<?> cl) throws IOException {
        return cl.getAnnotation(Named.class).value();
    }

    @Override
    @SuppressWarnings("checkstyle:MethodLength")
    public void beforeEach(ExtensionContext context) throws Exception {
        setContext(context);

        String pluginBasedir = MavenDIExtension.getBasedir();

        // The method-level annotation wins; otherwise the test class and its enclosing classes are searched.
        Optional<Basedir> basedirAnnotation = AnnotationSupport.findAnnotation(
                        context.getElement().orElseThrow(), Basedir.class)
                .or(() -> AnnotationSupport.findAnnotation(
                        context.getRequiredTestClass(), Basedir.class, context.getEnclosingTestClasses()));
        String basedir = basedirAnnotation.map(Basedir::value).orElse(pluginBasedir);
        if (basedir.isEmpty()) {
            // the package directory of the test class on the test classpath, as in the Maven 3 harness
            basedir = packageDirectory(context.getRequiredTestClass()).orElse(pluginBasedir);
        } else {
            basedir = basedir.replace("${basedir}", pluginBasedir);
        }

        context.getStore(MOJO_EXTENSION).put(BASEDIR_KEY, basedir);

        /*
           binder.install(ProviderMethodsModule.forObject(context.getRequiredTestInstance()));
           binder.requestInjection(context.getRequiredTestInstance());
           binder.bind(ExtensionContext.class).toInstance(context);
           // Load maven 4 api Services interfaces and try to bind them to the (possible) mock instances
           // returned by the (possibly) mock InternalSession
           try {
               for (ClassPath.ClassInfo clazz :
                       ClassPath.from(getClassLoader()).getAllClasses()) {
                   if ("org.apache.maven.api.services".equals(clazz.getPackageName())) {
                       Class<?> load = clazz.load();
                       if (Service.class.isAssignableFrom(load)) {
                           Class<Service> svc = (Class) load;
                           binder.bind(svc).toProvider(() -> {
                               try {
                                   return getContainer()
                                           .lookup(InternalSession.class)
                                           .getService(svc);
                               } catch (ComponentLookupException e) {
                                   throw new RuntimeException("Unable to lookup service " + svc.getName());
                               }
                           });
                       }
                   }
               }
           } catch (Exception e) {
               throw new RuntimeException("Unable to bind session services", e);
           }

        */

        Path basedirPath = Path.of(getBasedir());

        InjectMojo methodMojo = AnnotationSupport.findAnnotation(
                        context.getElement().orElseThrow(), InjectMojo.class)
                .orElse(null);
        InjectMojo parameterMojo = findParameterInjectMojo(context);
        InjectMojo mojo = methodMojo != null ? methodMojo : parameterMojo;
        // A POM given on a test method parameter configures the project too, so it is read
        // here, where the Project singleton is created, and not only in resolveParameter().
        String pom = mojo != null ? mojo.pom() : "";
        if (pom.isEmpty() && parameterMojo != null) {
            pom = parameterMojo.pom();
        }
        context.getStore(MOJO_EXTENSION).put(POM_KEY, pom);
        Model defaultModel = Model.newBuilder()
                .groupId("myGroupId")
                .artifactId("myArtifactId")
                .version("1.0-SNAPSHOT")
                .packaging("jar")
                .build(Build.newBuilder()
                        .directory(basedirPath.resolve("target").toString())
                        .outputDirectory(basedirPath.resolve("target/classes").toString())
                        .sources(List.of(
                                Source.newBuilder()
                                        .scope("main")
                                        .lang("java")
                                        .directory(basedirPath
                                                .resolve("src/main/java")
                                                .toString())
                                        .build(),
                                Source.newBuilder()
                                        .scope("main")
                                        .lang("resources")
                                        .directory(basedirPath
                                                .resolve("src/main/resources")
                                                .toString())
                                        .build(),
                                Source.newBuilder()
                                        .scope("test")
                                        .lang("java")
                                        .directory(basedirPath
                                                .resolve("src/test/java")
                                                .toString())
                                        .build(),
                                Source.newBuilder()
                                        .scope("test")
                                        .lang("resources")
                                        .directory(basedirPath
                                                .resolve("src/test/resources")
                                                .toString())
                                        .build()))
                        .testOutputDirectory(
                                basedirPath.resolve("target/test-classes").toString())
                        .build())
                .build();
        Path[] modelPath = new Path[] {null};
        Model tmodel = null;
        if (mojo != null) {
            if (!pom.isEmpty()) {
                try (Reader r = openPomUrl(context.getRequiredTestClass(), pom, modelPath)) {
                    tmodel = new MavenStaxReader().read(r);
                }
            } else if (basedirAnnotation.isPresent()) {
                // only an explicit @Basedir falls back to its pom.xml; the default basedir is the plugin's own
                Path pomPath = basedirPath.resolve("pom.xml");
                if (Files.exists(pomPath)) {
                    try (Reader r = Files.newBufferedReader(pomPath)) {
                        tmodel = new MavenStaxReader().read(r);
                        modelPath[0] = pomPath;
                    }
                }
            }
        }
        Model model;
        if (tmodel == null) {
            model = defaultModel;
        } else {
            model = new MavenMerger().merge(tmodel, defaultModel, false, null);
        }
        final Model alignedModel =
                new DefaultModelPathTranslator().alignToBaseDirectory(model, Path.of(getBasedir()), null);
        context.getStore(MOJO_EXTENSION).put(Model.class, alignedModel);

        // mojo execution
        // Map<Object, Object> map = getInjector().getContext().getContextData();
        PluginDescriptor pluginDescriptor;
        ClassLoader classLoader = context.getRequiredTestClass().getClassLoader();
        try (InputStream is = requireNonNull(
                        classLoader.getResourceAsStream(getPluginDescriptorLocation()),
                        "Unable to find plugin descriptor: " + getPluginDescriptorLocation());
                Reader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            // new InterpolationFilterReader(reader, map, "${", "}");
            pluginDescriptor = new PluginDescriptorStaxReader().read(reader);
        }
        context.getStore(MOJO_EXTENSION).put(PluginDescriptor.class, pluginDescriptor);
        // for (ComponentDescriptor<?> desc : pluginDescriptor.getComponents()) {
        //    getContainer().addComponentDescriptor(desc);
        // }

        @SuppressWarnings({"unused", "MagicNumber"})
        class Foo {

            @Provides
            @Singleton
            @Priority(-10)
            private InternalSession createSession() {
                MojoTest mojoTest = context.getRequiredTestClass().getAnnotation(MojoTest.class);
                if (mojoTest != null && mojoTest.realSession()) {
                    // Try to create a real session using ApiRunner without compile-time dependency
                    try {
                        Class<?> apiRunner = Class.forName("org.apache.maven.impl.standalone.ApiRunner");
                        Object session = apiRunner.getMethod("createSession").invoke(null);
                        return (InternalSession) session;
                    } catch (Throwable t) {
                        // Explicit request: do not fall back; abort the test with details instead of mocking
                        throw new org.opentest4j.TestAbortedException(
                                "@MojoTest(realSession=true) requested but could not create a real session.", t);
                    }
                }
                return SessionMock.getMockSession(getBasedir());
            }

            @Provides
            @Singleton
            @Priority(-10)
            private Project createProject(InternalSession s) {
                ProjectStub stub = new ProjectStub();
                if (!"pom".equals(alignedModel.getPackaging())) {
                    ProducedArtifactStub artifact = new ProducedArtifactStub(
                            alignedModel.getGroupId(),
                            alignedModel.getArtifactId(),
                            "",
                            alignedModel.getVersion(),
                            alignedModel.getPackaging());
                    stub.setMainArtifact(artifact);
                }
                stub.setModel(alignedModel);
                stub.setBasedir(Path.of(MojoExtension.getBasedir()));
                stub.setPomPath(modelPath[0]);
                s.getService(ArtifactManager.class).setPath(stub.getPomArtifact(), modelPath[0]);
                return stub;
            }

            @Provides
            @Singleton
            @Priority(-10)
            private MojoExecution createMojoExecution() {
                MojoExecutionStub mes = new MojoExecutionStub("executionId", null);
                if (mojo != null) {
                    String goal = mojo.goal();
                    int idx = goal.lastIndexOf(':');
                    if (idx >= 0) {
                        goal = goal.substring(idx + 1);
                    }
                    mes.setGoal(goal);
                    for (MojoDescriptor md : pluginDescriptor.getMojos()) {
                        if (goal.equals(md.getGoal())) {
                            mes.setDescriptor(md);
                        }
                    }
                    if (mes.descriptor() == null) {
                        throw new IllegalStateException("No mojo with goal '" + goal + "' in plugin "
                                + pluginDescriptor.getId() + "; available goals: "
                                + pluginDescriptor.getMojos().stream()
                                        .map(MojoDescriptor::getGoal)
                                        .collect(Collectors.toList()));
                    }
                }
                PluginStub plugin = new PluginStub();
                plugin.setDescriptor(pluginDescriptor);
                mes.setPlugin(plugin);
                return mes;
            }

            @Provides
            @Singleton
            @Priority(-10)
            private Logger createLogger() {
                return LoggerManager.get().getLogger("anonymous");
            }

            @Provides
            @Singleton
            @Priority(-10)
            @SuppressWarnings("deprecation")
            private Log createLog(Logger logger) {
                // DefaultLogger implements both Logger and Log; cast is safe here
                if (logger instanceof Log log) {
                    return log;
                }
                throw new IllegalStateException(
                        "Logger implementation does not implement the deprecated Log interface: "
                                + logger.getClass().getName());
            }

            @Provides
            static RepositorySystemSupplier newRepositorySystemSupplier() {
                return new RepositorySystemSupplier();
            }

            @Provides
            static RepositorySystem newRepositorySystem(RepositorySystemSupplier repositorySystemSupplier) {
                return repositorySystemSupplier.getRepositorySystem();
            }

            @Provides
            @Priority(10)
            static RepositoryFactory newRepositoryFactory(Session session) {
                return session.getService(RepositoryFactory.class);
            }

            @Provides
            @Priority(10)
            static VersionParser newVersionParser(Session session) {
                return session.getService(VersionParser.class);
            }

            @Provides
            @Priority(10)
            static LocalRepositoryManager newLocalRepositoryManager(Session session) {
                return session.getService(LocalRepositoryManager.class);
            }

            @Provides
            @Priority(10)
            static ArtifactInstaller newArtifactInstaller(Session session) {
                return session.getService(ArtifactInstaller.class);
            }

            @Provides
            @Priority(10)
            static ArtifactDeployer newArtifactDeployer(Session session) {
                return session.getService(ArtifactDeployer.class);
            }

            @Provides
            @Priority(10)
            static ArtifactManager newArtifactManager(Session session) {
                return session.getService(ArtifactManager.class);
            }

            @Provides
            @Priority(10)
            static ProjectManager newProjectManager(Session session) {
                return session.getService(ProjectManager.class);
            }

            @Provides
            @Priority(10)
            static ArtifactFactory newArtifactFactory(Session session) {
                return session.getService(ArtifactFactory.class);
            }

            @Provides
            @Priority(10)
            static ProjectBuilder newProjectBuilder(Session session) {
                return session.getService(ProjectBuilder.class);
            }

            @Provides
            @Priority(10)
            static ModelXmlFactory newModelXmlFactory(Session session) {
                return session.getService(ModelXmlFactory.class);
            }
        }

        getInjector().bindInstance(Foo.class, new Foo());

        getInjector().injectInstance(context.getRequiredTestInstance());

        //        SessionScope sessionScope = getInjector().getInstance(SessionScope.class);
        //        sessionScope.enter();
        //        sessionScope.seed(Session.class, s);
        //        sessionScope.seed(InternalSession.class, s);

        //        MojoExecutionScope mojoExecutionScope = getInjector().getInstance(MojoExecutionScope.class);
        //        mojoExecutionScope.enter();
        //        mojoExecutionScope.seed(Project.class, p);
        //        mojoExecutionScope.seed(MojoExecution.class, me);
    }

    /**
     * Returns the {@link InjectMojo} declared on a parameter of the current test method, if any.
     */
    private static InjectMojo findParameterInjectMojo(ExtensionContext context) {
        return context.getTestMethod()
                .flatMap(m -> Arrays.stream(m.getParameters())
                        .map(p -> p.getAnnotation(InjectMojo.class))
                        .filter(Objects::nonNull)
                        .findFirst())
                .orElse(null);
    }

    private Reader openPomUrl(Class<?> holder, String pom, Path[] modelPath) throws IOException {
        if (pom.startsWith("file:")) {
            Path path = Path.of(getBasedir()).resolve(pom.substring("file:".length()));
            modelPath[0] = path;
            return Files.newBufferedReader(path);
        } else if (pom.startsWith("classpath:")) {
            URL url = holder.getResource(pom.substring("classpath:".length()));
            if (url == null) {
                throw new IllegalStateException("Unable to find pom on classpath: " + pom);
            }
            return new InputStreamReader(url.openStream(), StandardCharsets.UTF_8);
        } else if (pom.stripLeading().startsWith("<")) {
            // inline XML, with or without a prolog or a namespace on the root element; an XML prolog must come first
            return new StringReader(pom.stripLeading());
        } else {
            Path path = Path.of(getBasedir()).resolve(pom);
            modelPath[0] = path;
            return Files.newBufferedReader(path);
        }
    }

    private static Optional<String> packageDirectory(Class<?> testClass) {
        URL packageDir = testClass.getResource("");
        if (packageDir == null || !"file".equals(packageDir.getProtocol())) {
            return Optional.empty();
        }
        try {
            return Optional.of(Path.of(packageDir.toURI()).toString());
        } catch (URISyntaxException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    protected String getPluginDescriptorLocation() {
        return "META-INF/maven/plugin.xml";
    }

    protected String[] mojoCoordinates(String goal) throws Exception {
        if (goal.matches(".*:.*:.*:.*")) {
            return goal.split(":");
        } else {
            Path pluginPom = Path.of(getPluginBasedir(), "pom.xml");
            org.apache.maven.api.model.Model pomModel;
            try (Reader reader = Files.newBufferedReader(pluginPom)) {
                pomModel = new MavenStaxReader().read(reader);
            }
            String artifactId = pomModel.getArtifactId();
            String rawGroupId = resolveGroupId(pomModel);
            String groupId = interpolateModel(pluginPom, pomModel, rawGroupId);
            String rawVersion = resolveVersion(pomModel);
            String version = interpolateModel(pluginPom, pomModel, rawVersion);
            return new String[] {groupId, artifactId, version, goal};
        }
    }

    private static String resolveGroupId(org.apache.maven.api.model.Model model) throws Exception {
        if (model.getGroupId() != null && !model.getGroupId().isEmpty()) {
            return model.getGroupId();
        }
        if (model.getParent() != null && model.getParent().getGroupId() != null) {
            return model.getParent().getGroupId();
        }
        throw new Exception("unable to determine groupId for artifact: " + model.getArtifactId());
    }

    private static String resolveVersion(org.apache.maven.api.model.Model model) throws Exception {
        if (model.getVersion() != null && !model.getVersion().isEmpty()) {
            return model.getVersion();
        }
        if (model.getParent() != null && model.getParent().getVersion() != null) {
            return model.getParent().getVersion();
        }
        throw new Exception("unable to determine version for artifact: " + model.getArtifactId());
    }

    private XmlNode finalizeConfig(XmlNode config, MojoDescriptor mojoDescriptor) {
        List<XmlNode> children = new ArrayList<>();
        if (mojoDescriptor != null) {
            XmlNode defaultConfiguration;
            defaultConfiguration = MojoDescriptorCreator.convert(mojoDescriptor);
            for (Parameter parameter : mojoDescriptor.getParameters()) {
                XmlNode parameterConfiguration = config.child(parameter.getName());
                if (parameterConfiguration == null) {
                    parameterConfiguration = config.child(parameter.getAlias());
                }
                XmlNode parameterDefaults = defaultConfiguration.child(parameter.getName());
                parameterConfiguration = XmlService.merge(parameterConfiguration, parameterDefaults, Boolean.TRUE);
                if (parameterConfiguration != null) {
                    Map<String, String> attributes = new HashMap<>(parameterConfiguration.attributes());
                    parameterConfiguration = XmlNode.newInstance(
                            parameter.getName(),
                            parameterConfiguration.value(),
                            attributes,
                            parameterConfiguration.children(),
                            parameterConfiguration.inputLocation());

                    children.add(parameterConfiguration);
                }
            }
        }
        return XmlNode.newInstance("configuration", null, null, children, null);
    }

    /**
     * Resolves {@code ${...}} references in a plugin POM value, such as a CI-friendly
     * {@code ${revision}} version, from the POM's {@code <properties>} and then from the
     * system properties.
     */
    private static String interpolateModel(Path pluginPom, org.apache.maven.api.model.Model model, String value)
            throws Exception {
        Map<String, String> properties = model.getProperties();
        String interpolated;
        try {
            interpolated = INTERPOLATOR.interpolate(
                    value, key -> Optional.ofNullable(properties.get(key)).orElseGet(() -> System.getProperty(key)));
        } catch (StringInterpolatorException e) {
            throw new Exception("unable to resolve " + value + " in " + pluginPom + ": " + e.getMessage(), e);
        }
        if (interpolated.contains("${")) {
            throw new Exception("unable to resolve " + value + " in " + pluginPom);
        }
        return interpolated;
    }

    /**
     * Convenience method to obtain the value of a variable on a mojo that might not have a getter.
     * <br>
     * NOTE: the caller is responsible for casting to what the desired type is.
     */
    public static Object getVariableValueFromObject(Object object, String variable) throws IllegalAccessException {
        Field field = getFieldByNameIncludingSuperclasses(variable, object.getClass());
        requireNonNull(
                field,
                "Field " + variable + " not found in " + object.getClass().getName());
        field.setAccessible(true);
        return field.get(object);
    }

    /**
     * Convenience method to obtain all variables and values from the mojo (including its superclasses)
     * <br>
     * Note: the values in the map are of type Object so the caller is responsible for casting to desired types.
     */
    public static Map<String, Object> getVariablesAndValuesFromObject(Object object) throws IllegalAccessException {
        return getVariablesAndValuesFromObject(object.getClass(), object);
    }

    /**
     * Convenience method to obtain all variables and values from the mojo (including its superclasses)
     * <br>
     * Note: the values in the map are of type Object so the caller is responsible for casting to desired types.
     *
     * @return map of variable names and values
     */
    public static Map<String, Object> getVariablesAndValuesFromObject(Class<?> clazz, Object object)
            throws IllegalAccessException {
        Map<String, Object> map = new HashMap<>();
        Field[] fields = clazz.getDeclaredFields();
        AccessibleObject.setAccessible(fields, true);
        for (Field field : fields) {
            map.put(field.getName(), field.get(object));
        }
        Class<?> superclass = clazz.getSuperclass();
        if (!Object.class.equals(superclass)) {
            map.putAll(getVariablesAndValuesFromObject(superclass, object));
        }
        return map;
    }

    /**
     * Convenience method to set values to variables in objects that don't have setters
     */
    public static void setVariableValueToObject(Object object, String variable, Object value)
            throws IllegalAccessException {
        Field field = getFieldByNameIncludingSuperclasses(variable, object.getClass());
        requireNonNull(
                field,
                "Field " + variable + " not found in " + object.getClass().getName());
        field.setAccessible(true);
        field.set(object, value);
    }

    /**
     * Traverses the class hierarchy from {@code clazz} upward and returns the first
     * declared field matching {@code name}, or {@code null} if none is found.
     */
    private static Field getFieldByNameIncludingSuperclasses(String name, Class<?> clazz) {
        for (Class<?> type = clazz; type != null && type != Object.class; type = type.getSuperclass()) {
            try {
                return type.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // continue
            }
        }
        return null;
    }

    static class WrapEvaluator implements MojoExpressionEvaluator {

        private final Injector injector;
        private final MojoExpressionEvaluator evaluator;

        WrapEvaluator(Injector injector, MojoExpressionEvaluator evaluator) {
            this.injector = injector;
            this.evaluator = evaluator;
        }

        @Override
        public Object evaluate(String expression, Class<?> type) throws Exception {
            Object value = evaluator.evaluate(expression, type);
            if (value == null) {
                String expr = stripTokens(expression);
                if (expr != null) {
                    try {
                        value = injector.getInstance(Key.of(type, expr));
                    } catch (DIException e) {
                        // nothing
                    }
                }
            }
            return value;
        }

        private String stripTokens(String expr) {
            if (expr.startsWith("${") && expr.endsWith("}")) {
                return expr.substring(2, expr.length() - 1);
            }
            return null;
        }

        @Override
        public File alignToBaseDirectory(File path) {
            return evaluator.alignToBaseDirectory(path);
        }
    }

    /*
    private Scope getScopeInstanceOrNull(final Injector injector, final Binding<?> binding) {
        return binding.acceptScopingVisitor(new DefaultBindingScopingVisitor<Scope>() {

            @Override
            public Scope visitScopeAnnotation(Class<? extends Annotation> scopeAnnotation) {
                throw new RuntimeException(String.format(
                        "I don't know how to handle the scopeAnnotation: %s", scopeAnnotation.getCanonicalName()));
            }

            @Override
            public Scope visitNoScoping() {
                if (binding instanceof LinkedKeyBinding) {
                    Binding<?> childBinding = injector.getBinding(((LinkedKeyBinding) binding).getLinkedKey());
                    return getScopeInstanceOrNull(injector, childBinding);
                }
                return null;
            }

            @Override
            public Scope visitEagerSingleton() {
                return Scopes.SINGLETON;
            }

            public Scope visitScope(Scope scope) {
                return scope;
            }
        });
    }*/

}
