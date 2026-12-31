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
package org.apache.maven.cli;

import javax.inject.Inject;
import javax.inject.Named;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.commons.cli.ParseException;
import org.apache.maven.Maven;
import org.apache.maven.eventspy.internal.EventSpyDispatcher;
import org.apache.maven.jline.MessageUtils;
import org.apache.maven.model.building.ModelProcessor;
import org.apache.maven.repository.internal.MavenRepositorySystemUtils;
import org.apache.maven.toolchain.building.ToolchainsBuildingRequest;
import org.apache.maven.toolchain.building.ToolchainsBuildingResult;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.classworlds.ClassWorld;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.collection.CollectRequest;
import org.eclipse.aether.repository.LocalRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.sonatype.plexus.components.cipher.DefaultPlexusCipher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;

public class MavenCliTest {
    MavenCli cli;

    private String origBasedir;

    @BeforeEach
    public void setUp() {
        cli = new MavenCli();
        origBasedir = System.getProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY);
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (origBasedir != null) {
            System.setProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY, origBasedir);
        } else {
            System.getProperties().remove(MavenCli.MULTIMODULE_PROJECT_DIRECTORY);
        }
    }

    /**
     * With redirected streams there is no console, and the password is read from the standard input, as the
     * encryption printed an empty result otherwise (MNG-8398).
     */
    @Test
    public void testReadPasswordFromRedirectedInput() throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream("secret\nignored\n".getBytes(StandardCharsets.UTF_8));

        assertEquals("secret", MavenCli.readPassword(null, in, "Password: "));
    }

    @Test
    public void testReadPasswordFromRedirectedInputIsDecodedAsUtf8() throws Exception {
        ByteArrayInputStream in = new ByteArrayInputStream("p\u00e4ss\u20ac\n".getBytes(StandardCharsets.UTF_8));

        assertEquals("p\u00e4ss\u20ac", MavenCli.readPassword(null, in, "Password: "));
    }

    @Test
    public void testReadPasswordRejectsMissingPassword() {
        assertThrows(
                IllegalStateException.class,
                () -> MavenCli.readPassword(null, new ByteArrayInputStream(new byte[0]), "Password: "));
        assertThrows(
                IllegalStateException.class,
                () -> MavenCli.readPassword(
                        null, new ByteArrayInputStream("\n".getBytes(StandardCharsets.UTF_8)), "Password: "));
    }

    @Test
    public void testReadMasterPassword(@TempDir Path tempDir) throws Exception {
        DefaultPlexusCipher cipher = new DefaultPlexusCipher();
        Path file = settingsSecurity(tempDir, cipher.encryptAndDecorate("master", "settings.security"));

        assertEquals("master", MavenCli.readMasterPassword(cipher, file.toString()));
        // the location may be a URL as well as a path
        assertEquals(
                "master",
                MavenCli.readMasterPassword(cipher, "file://" + file.toUri().getPath()));
    }

    @Test
    public void testReadMasterPasswordRejectsMissingFile(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("settings-security.xml");

        String message = masterPasswordFailure(file).getMessage();

        assertTrue(message.contains(file + " does not exist"), message);
        assertTrue(message.contains("--encrypt-master-password"), message);
    }

    @Test
    public void testReadMasterPasswordRejectsUnparsableFile(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("settings-security.xml");
        Files.write(file, "not xml".getBytes(StandardCharsets.UTF_8));

        IllegalStateException e = masterPasswordFailure(file);

        assertTrue(e.getMessage().contains("Cannot read the settings security file " + file), e.getMessage());
        assertNotNull(e.getCause());
    }

    @Test
    public void testReadMasterPasswordRejectsMissingMaster(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("settings-security.xml");
        Files.write(file, "<settingsSecurity/>".getBytes(StandardCharsets.UTF_8));

        String message = masterPasswordFailure(file).getMessage();

        assertTrue(message.contains("Master password is not set in the settings security file " + file), message);
    }

    /**
     * A master password that the built-in key does not decrypt used to surface as a {@code BadPaddingException} or an
     * {@code ArrayIndexOutOfBoundsException} from the cipher, with no hint at the file or the fix.
     */
    @Test
    public void testReadMasterPasswordRejectsUndecryptableMaster(@TempDir Path tempDir) throws Exception {
        DefaultPlexusCipher cipher = new DefaultPlexusCipher();
        String[] masters = {
            // a server password, encrypted with a master password instead of the built-in key
            cipher.encryptAndDecorate("secret", "master"), "plain-text-master", "{not base64 !!}"
        };

        for (String master : masters) {
            Path file = settingsSecurity(tempDir, master);

            IllegalStateException e = masterPasswordFailure(file);

            assertTrue(e.getMessage().contains("Cannot decrypt the master password"), e.getMessage());
            assertTrue(e.getMessage().contains(file.toString()), e.getMessage());
            assertTrue(e.getMessage().contains("--encrypt-master-password"), e.getMessage());
            assertNull(e.getCause(), "the cipher failure must not reach the default output");
            assertEquals(1, e.getSuppressed().length);
        }
    }

    private static Path settingsSecurity(Path dir, String master) throws IOException {
        Path file = dir.resolve("settings-security.xml");
        String xml = "<settingsSecurity><master>" + master + "</master></settingsSecurity>";
        return Files.write(file, xml.getBytes(StandardCharsets.UTF_8));
    }

    private static IllegalStateException masterPasswordFailure(Path file) {
        return assertThrows(
                IllegalStateException.class,
                () -> MavenCli.readMasterPassword(new DefaultPlexusCipher(), file.toString()));
    }

    /**
     * An empty or otherwise unparsable extensions descriptor should fail with a message naming the file, not a bare
     * {@code EOFException} from the XML parser (MNG-8369).
     */
    @Test
    public void testReadCoreExtensionsDescriptorRejectsUnparsableFile(@TempDir Path tempDir) throws Exception {
        Path extensionsFile = tempDir.resolve("extensions.xml");
        Files.createFile(extensionsFile);

        IOException e = assertThrows(IOException.class, () -> cli.readCoreExtensionsDescriptor(extensionsFile));

        assertTrue(e.getMessage().contains(extensionsFile.toString()), e.getMessage());
    }

    @Test
    public void testCalculateDegreeOfConcurrency() {
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("0"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("-1"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("0x4"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("1.0"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("1."));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("AA"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("C"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("C2.2C"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("C2.2"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("2C2"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("CXXX"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("XXXC"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("1c"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency(" 1c"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("1c "));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency(" 1c "));

        int cpus = Runtime.getRuntime().availableProcessors();
        assertEquals((int) (cpus * 2.2), cli.calculateDegreeOfConcurrency("2.2C"));
        assertEquals(1, cli.calculateDegreeOfConcurrency("0.0001C"));
        assertEquals(1 * cpus, cli.calculateDegreeOfConcurrency(" 1C"));
        assertEquals(1 * cpus, cli.calculateDegreeOfConcurrency(" 1C "));
        assertEquals(1, cli.calculateDegreeOfConcurrency(" 1"));
        assertEquals(1, cli.calculateDegreeOfConcurrency(" 1 "));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("-2.2C"));
        assertThrows(IllegalArgumentException.class, () -> cli.calculateDegreeOfConcurrency("0C"));
    }

    @Test
    public void testOptionalProfiles() throws Exception {
        List<String> active = new ArrayList<>();
        List<String> inactive = new ArrayList<>();

        MavenCli.performProfileActivation(
                new CLIManager().parse(new String[] {
                    "-P", "?run-its,+?docs,-?slow,!?legacy,plain,-off,!gone", "-P", " ?spaced , +?more "
                }),
                active,
                inactive);

        assertEquals(Arrays.asList("run-its", "docs", "plain", "spaced", "more"), active);
        assertEquals(Arrays.asList("slow", "legacy", "off", "gone"), inactive);
    }

    @Test
    public void testDegenerateProfileTokens() throws Exception {
        List<String> active = new ArrayList<>();
        List<String> inactive = new ArrayList<>();

        MavenCli.performProfileActivation(
                new CLIManager().parse(new String[] {"-P", "?,!,+,-,+?,-?,!?,,"}), active, inactive);

        assertTrue(active.isEmpty());
        assertTrue(inactive.isEmpty());
    }

    @Test
    public void testMavenConfig() throws Exception {
        System.setProperty(
                MavenCli.MULTIMODULE_PROJECT_DIRECTORY, new File("src/test/projects/config").getCanonicalPath());
        CliRequest request = new CliRequest(new String[0], null);

        // read .mvn/maven.config
        cli.initialize(request);
        cli.cli(request);
        assertEquals("multithreaded", request.commandLine.getOptionValue(CLIManager.BUILDER));
        assertEquals("8", request.commandLine.getOptionValue(CLIManager.THREADS));

        // override from command line
        request = new CliRequest(new String[] {"--builder", "foobar"}, null);
        cli.cli(request);
        assertEquals("foobar", request.commandLine.getOptionValue("builder"));
    }

    @Test
    public void testMavenConfigInvalid() throws Exception {
        System.setProperty(
                MavenCli.MULTIMODULE_PROJECT_DIRECTORY,
                new File("src/test/projects/config-illegal").getCanonicalPath());
        CliRequest request = new CliRequest(new String[0], null);

        cli.initialize(request);
        try {
            cli.cli(request);
            fail();
        } catch (ParseException expected) {

        }
    }

    /**
     * MNG-11167: {@code multiModuleProjectDirectory} must keep the path as given, not the path that
     * {@link File#getCanonicalFile()} resolves a symlinked (or, on Windows, a mapped network drive)
     * segment to, or every module/parent path resolved relative to it inherits the wrong base.
     */
    @Test
    public void testMultiModuleProjectDirectoryIsNotResolvedThroughASymlink(@TempDir Path tempDir) throws Exception {
        Path real = Files.createDirectories(tempDir.resolve("real"));
        Path link = tempDir.resolve("link");
        try {
            Files.createSymbolicLink(link, real);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "symbolic links are not supported on this machine");
        }

        System.setProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY, link.toString());
        CliRequest request = new CliRequest(new String[0], null);

        cli.initialize(request);

        assertEquals(link.toString(), request.multiModuleProjectDirectory.getPath());
    }

    /**
     * Read .mvn/maven.config with the following definitions:
     * <pre>
     *   -T
     *   3
     *   -Drevision=1.3.0
     *   "-Dlabel=Apache Maven"
     * </pre>
     * and check if the {@code -T 3} option can be overwritten via command line
     * argument.
     *
     * @throws Exception in case of failure.
     */
    @Test
    public void testMVNConfigurationThreadCanBeOverwrittenViaCommandLine() throws Exception {
        System.setProperty(
                MavenCli.MULTIMODULE_PROJECT_DIRECTORY,
                new File("src/test/projects/mavenConfigProperties").getCanonicalPath());
        CliRequest request = new CliRequest(new String[] {"-T", "5"}, null);

        cli.initialize(request);
        // read .mvn/maven.config
        cli.cli(request);

        assertEquals("5", request.commandLine.getOptionValue(CLIManager.THREADS));
    }

    /**
     * Read .mvn/maven.config with the following definitions:
     * <pre>
     *   -T
     *   3
     *   -Drevision=1.3.0
     *   "-Dlabel=Apache Maven"
     * </pre>
     * and check if the {@code -Drevision-1.3.0} option can be overwritten via command line
     * argument.
     *
     * @throws Exception
     */
    @Test
    public void testMVNConfigurationDefinedPropertiesCanBeOverwrittenViaCommandLine() throws Exception {
        System.setProperty(
                MavenCli.MULTIMODULE_PROJECT_DIRECTORY,
                new File("src/test/projects/mavenConfigProperties").getCanonicalPath());
        CliRequest request = new CliRequest(new String[] {"-Drevision=8.1.0"}, null);

        cli.initialize(request);
        // read .mvn/maven.config
        cli.cli(request);
        cli.properties(request);

        String revision = request.getUserProperties().getProperty("revision");
        assertEquals("8.1.0", revision);
    }

    /**
     * Read .mvn/maven.config with the following definitions:
     * <pre>
     *   -T
     *   3
     *   -Drevision=1.3.0
     *   "-Dlabel=Apache Maven"
     * </pre>
     * and check if the {@code -Drevision-1.3.0} option can be overwritten via command line
     * argument.
     *
     * @throws Exception
     */
    @Test
    public void testMVNConfigurationCLIRepeatedPropertiesLastWins() throws Exception {
        System.setProperty(
                MavenCli.MULTIMODULE_PROJECT_DIRECTORY,
                new File("src/test/projects/mavenConfigProperties").getCanonicalPath());
        CliRequest request = new CliRequest(new String[] {"-Drevision=8.1.0", "-Drevision=8.2.0"}, null);

        cli.initialize(request);
        // read .mvn/maven.config
        cli.cli(request);
        cli.properties(request);

        String revision = request.getUserProperties().getProperty("revision");
        assertEquals("8.2.0", revision);
    }

    /**
     * Read .mvn/maven.config with the following definitions:
     * <pre>
     *   -T
     *   3
     *   -Drevision=1.3.0
     *   "-Dlabel=Apache Maven"
     * </pre>
     * and check if the {@code -Drevision-1.3.0} option can be overwritten via command line argument when there are
     * funky arguments present.
     *
     * @throws Exception
     */
    @Test
    public void testMVNConfigurationFunkyArguments() throws Exception {
        System.setProperty(
                MavenCli.MULTIMODULE_PROJECT_DIRECTORY,
                new File("src/test/projects/mavenConfigProperties").getCanonicalPath());
        CliRequest request = new CliRequest(
                new String[] {
                    "-Drevision=8.1.0", "--file=-Dpom.xml", "\"-Dfoo=bar ", "\"-Dfoo2=bar two\"", "-Drevision=8.2.0"
                },
                null);

        cli.initialize(request);
        // read .mvn/maven.config
        cli.cli(request);
        cli.properties(request);

        assertEquals("3", request.commandLine.getOptionValue(CLIManager.THREADS));

        String revision = request.getUserProperties().getProperty("revision");
        assertEquals("8.2.0", revision);

        assertEquals("bar ", request.getUserProperties().getProperty("foo"));
        assertEquals("bar two", request.getUserProperties().getProperty("foo2"));
        assertEquals("Apache Maven", request.getSystemProperties().getProperty("label"));

        assertEquals("-Dpom.xml", request.getCommandLine().getOptionValue(CLIManager.ALTERNATE_POM_FILE));
    }

    @Nested
    class StyleColors {

        @BeforeEach
        public void setUp() {
            MessageUtils.systemInstall();
        }

        @Test
        public void testStyleColors() throws Exception {
            CliRequest request;

            MessageUtils.setColorEnabled(true);
            request = new CliRequest(new String[] {"-B"}, null);
            cli.cli(request);
            cli.properties(request);
            cli.logging(request);
            assertFalse(MessageUtils.isColorEnabled());

            MessageUtils.setColorEnabled(true);
            request = new CliRequest(new String[] {"-l", "target/temp/mvn.log"}, null);
            request.workingDirectory = "target/temp";
            cli.cli(request);
            cli.properties(request);
            cli.logging(request);
            assertFalse(MessageUtils.isColorEnabled());

            MessageUtils.setColorEnabled(false);
            request = new CliRequest(new String[] {"-Dstyle.color=always"}, null);
            cli.cli(request);
            cli.properties(request);
            cli.logging(request);
            assertTrue(MessageUtils.isColorEnabled());

            MessageUtils.setColorEnabled(true);
            request = new CliRequest(new String[] {"-Dstyle.color=never"}, null);
            cli.cli(request);
            cli.properties(request);
            cli.logging(request);
            assertFalse(MessageUtils.isColorEnabled());

            MessageUtils.setColorEnabled(false);
            request = new CliRequest(new String[] {"-Dstyle.color=always", "-B", "-l", "target/temp/mvn.log"}, null);
            request.workingDirectory = "target/temp";
            cli.cli(request);
            cli.properties(request);
            cli.logging(request);
            assertTrue(MessageUtils.isColorEnabled());

            try {
                MessageUtils.setColorEnabled(false);
                request = new CliRequest(new String[] {"-Dstyle.color=maybe", "-B", "-l", "target/temp/mvn.log"}, null);
                request.workingDirectory = "target/temp";
                cli.cli(request);
                cli.properties(request);
                cli.logging(request);
                fail("maybe is not a valid option");
            } catch (IllegalArgumentException e) {
                // noop
            }
        }

        @Test
        void testDumpTerminal() throws Exception {
            // test provide own sys out which is not a tty
            // similar will be with redirected output
            // check that colors are disabled

            MessageUtils.setColorEnabled(true);
            CliRequest request = new CliRequest(new String[] {}, null);
            cli.cli(request);
            cli.properties(request);
            cli.logging(request);
            assertFalse(MessageUtils.isColorEnabled());
        }
    }

    /**
     * Verifies MNG-6558
     */
    @Test
    public void testToolchainsBuildingEvents() throws Exception {
        final EventSpyDispatcher eventSpyDispatcherMock = mock(EventSpyDispatcher.class);
        MavenCli customizedMavenCli = new MavenCli() {
            @Override
            protected void customizeContainer(PlexusContainer container) {
                super.customizeContainer(container);
                container.addComponent(eventSpyDispatcherMock, "org.apache.maven.eventspy.internal.EventSpyDispatcher");
                container.addComponent(mock(Maven.class), "org.apache.maven.Maven");
            }
        };

        CliRequest cliRequest = new CliRequest(new String[] {}, null);

        customizedMavenCli.cli(cliRequest);
        customizedMavenCli.logging(cliRequest);
        customizedMavenCli.container(cliRequest);
        customizedMavenCli.toolchains(cliRequest);

        InOrder orderdEventSpyDispatcherMock = inOrder(eventSpyDispatcherMock);
        orderdEventSpyDispatcherMock
                .verify(eventSpyDispatcherMock, times(1))
                .onEvent(any(ToolchainsBuildingRequest.class));
        orderdEventSpyDispatcherMock
                .verify(eventSpyDispatcherMock, times(1))
                .onEvent(any(ToolchainsBuildingResult.class));
    }

    /**
     * The embedded entry point never goes through {@code main}, so no terminal is installed (#13357).
     */
    @Nested
    class EmbeddedColor {

        @BeforeEach
        void setUp() {
            // restored by the outer @AfterEach
            System.setProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY, ".");
            MessageUtils.setColorEnabled(true);
        }

        @AfterEach
        void tearDown() {
            MessageUtils.setColorEnabled(true);
        }

        private String embeddedVersionOutput(String... extraArgs) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            String[] args = new String[extraArgs.length + 1];
            args[0] = "--version";
            System.arraycopy(extraArgs, 0, args, 1, extraArgs.length);
            assertEquals(0, new MavenCli().doMain(args, ".", new PrintStream(out, true), new PrintStream(err, true)));
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }

        @Test
        void colorYesEmitsAnsi() {
            String output = embeddedVersionOutput("--color=yes");

            assertTrue(output.contains("Apache Maven"));
            assertNotEquals(MessageUtils.stripAnsiCodes(output), output, "ANSI escapes expected: " + output);
        }

        @Test
        void colorNoAndAutoEmitNoAnsi() {
            String no = embeddedVersionOutput("--color=no");
            assertTrue(no.contains("Apache Maven"));
            assertEquals(MessageUtils.stripAnsiCodes(no), no);

            MessageUtils.setColorEnabled(true);
            String auto = embeddedVersionOutput();
            assertTrue(auto.contains("Apache Maven"));
            assertEquals(MessageUtils.stripAnsiCodes(auto), auto);
        }
    }

    /**
     * Verifies GH-13583: a core extension can use components of core that get other components injected, here the
     * dependency collector, although the realm of the extension does not import the container realm.
     */
    @Test
    public void testCoreExtensionCanCollectDependencies(@TempDir Path tempDir) throws Exception {
        assertCanCollectDependencies(tempDir, classWorld -> {
            ClassRealm extensionRealm = classWorld.newRealm("coreExtension>g:a:1", null);
            extensionRealm.setParentRealm(classWorld.getRealm("plexus.core"));
            return extensionRealm;
        });
    }

    /**
     * An extension in {@code lib/ext} runs in the core realm, which does not see the container realm either.
     */
    @Test
    public void testLibExtExtensionCanCollectDependencies(@TempDir Path tempDir) throws Exception {
        assertCanCollectDependencies(tempDir, classWorld -> classWorld.getRealm("plexus.core"));
    }

    /**
     * Without core extensions and {@code maven.ext.class.path} core itself runs in the core realm, and must not see the
     * components of build extensions and plugins.
     */
    @Test
    public void testCoreDoesNotSeeComponentsOfBuildExtension(@TempDir Path tempDir) throws Exception {
        Path index = tempDir.resolve("META-INF/sisu/javax.inject.Named");
        Files.createDirectories(index.getParent());
        Files.write(index, Arrays.asList(ExtensionComponent.class.getName(), ExtensionComponents.class.getName()));

        ClassLoader origTccl = Thread.currentThread().getContextClassLoader();
        CliRequest cliRequest = new CliRequest(new String[] {}, null);
        cliRequest.workingDirectory = tempDir.toString();
        cli.cli(cliRequest);
        cli.logging(cliRequest);
        try {
            DefaultPlexusContainer container = (DefaultPlexusContainer) cli.container(cliRequest);
            ClassRealm coreRealm = container.getContainerRealm();
            assertEquals("plexus.core", coreRealm.getId());

            ClassRealm extensionRealm = cliRequest.classWorld.newRealm("extension>g:a:1", null);
            extensionRealm.setParentRealm(coreRealm);
            extensionRealm.addURL(tempDir.toUri().toURL());
            container.discoverComponents(extensionRealm);

            Thread.currentThread().setContextClassLoader(extensionRealm);
            ExtensionComponents components = container.lookup(ExtensionComponents.class);
            int visibleToExtension = components.components.size();

            // the build may index the test classes, then core has a component of its own
            Thread.currentThread().setContextClassLoader(coreRealm);
            assertEquals(visibleToExtension - 1, components.components.size());
        } finally {
            Thread.currentThread().setContextClassLoader(origTccl);
        }
    }

    @Named
    static class ExtensionComponent {}

    @Named
    static class ExtensionComponents {
        @Inject
        Map<String, ExtensionComponent> components;
    }

    private void assertCanCollectDependencies(Path tempDir, RealmSource contextRealm) throws Exception {
        ClassLoader origTccl = Thread.currentThread().getContextClassLoader();
        CliRequest cliRequest = new CliRequest(new String[] {}, null);
        cliRequest.workingDirectory = tempDir.toString();
        cliRequest.userProperties.setProperty("maven.ext.class.path", tempDir.toString());
        cli.cli(cliRequest);
        cli.logging(cliRequest);
        try {
            PlexusContainer container = cli.container(cliRequest);
            assertEquals("maven.ext", container.getContainerRealm().getId());

            RepositorySystem repositorySystem = container.lookup(RepositorySystem.class);
            DefaultRepositorySystemSession session = MavenRepositorySystemUtils.newSession();
            session.setLocalRepositoryManager(
                    repositorySystem.newLocalRepositoryManager(session, new LocalRepository(tempDir.toFile())));

            Thread.currentThread().setContextClassLoader(contextRealm.get(cliRequest.classWorld));

            assertNotNull(repositorySystem.collectDependencies(session, new CollectRequest()));
        } finally {
            Thread.currentThread().setContextClassLoader(origTccl);
        }
    }

    private interface RealmSource {
        ClassRealm get(ClassWorld classWorld) throws Exception;
    }

    /**
     * MNG-7032: Disable colours for {@code --version} if {@code --batch-mode} is also given.
     * @throws Exception cli invocation.
     */
    @Test
    public void testVersionStringWithoutAnsi() throws Exception {
        // given
        // - request with version and batch mode
        CliRequest cliRequest = new CliRequest(new String[] {"--version", "--batch-mode"}, null);
        ByteArrayOutputStream systemOut = new ByteArrayOutputStream();
        PrintStream oldOut = System.out;
        System.setOut(new PrintStream(systemOut));

        System.setProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY, ".");

        // when
        try {
            assertEquals(0, cli.doMain(cliRequest));
        } finally {
            // restore sysout
            System.setOut(oldOut);
            System.clearProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY);
        }
        String versionOut = new String(systemOut.toByteArray(), StandardCharsets.UTF_8);

        assertTrue(versionOut.contains("Apache Maven"));

        // then
        assertEquals(MessageUtils.stripAnsiCodes(versionOut), versionOut);
    }

    @Test
    public void testPropertiesInterpolation() throws Exception {
        // Arrange
        CliRequest request = new CliRequest(
                new String[] {
                    "-Dfoo=bar",
                    "-DvalFound=s${foo}i",
                    "-DvalNotFound=s${foz}i",
                    "-DvalRootDirectory=${session.rootDirectory}/.mvn/foo",
                    "-DvalTopDirectory=${session.topDirectory}/pom.xml",
                    "-f",
                    "${session.rootDirectory}/my-child",
                    "prefix:3.0.0:${foo}",
                    "validate"
                },
                null);
        request.request.setRootDirectory(Paths.get("myRootDirectory"));
        request.request.setTopDirectory(Paths.get("myTopDirectory"));

        // Act
        cli.cli(request);
        cli.properties(request);

        // Assert
        assertEquals("sbari", request.getUserProperties().getProperty("valFound"));
        assertEquals("s${foz}i", request.getUserProperties().getProperty("valNotFound"));
        assertEquals("myRootDirectory/.mvn/foo", request.getUserProperties().getProperty("valRootDirectory"));
        assertEquals("myTopDirectory/pom.xml", request.getUserProperties().getProperty("valTopDirectory"));
        assertEquals("myRootDirectory/my-child", request.getCommandLine().getOptionValue('f'));
        assertArrayEquals(
                new String[] {"prefix:3.0.0:bar", "validate"},
                request.getCommandLine().getArgs());
    }

    @Test
    public void testDistinguishedEnvVariableTransformation() throws Exception {
        try {
            // Arrange
            String url = "https://testDistinguishedEnvVariableTransformation/something";
            System.setProperty("env.MAVEN_REPO_CENTRAL", url);
            CliRequest request = new CliRequest(new String[] {}, null);
            request.request.setRootDirectory(Paths.get("myRootDirectory"));
            request.request.setTopDirectory(Paths.get("myTopDirectory"));

            // Act
            cli.cli(request);
            cli.properties(request);

            // Assert
            assertEquals(url, request.getSystemProperties().getProperty("maven.repo.central"));
        } finally {
            System.clearProperty("env.MAVEN_REPO_CENTRAL");
        }
    }

    /**
     * Verifies that {@code commands()} prints usage and exits with 0 when no goals are specified
     * and no POM exists in the working directory — the main behavioural change in MNG-8346 / PR #13269.
     * Also verifies that the check is skipped when {@code -f}/{@code --file} is specified.
     */
    @Nested
    class CommandsHelpOnEmpty {

        private MavenCli.ExitException invokeCommands(CliRequest request) throws Exception {
            Method m = MavenCli.class.getDeclaredMethod("commands", CliRequest.class);
            m.setAccessible(true);
            try {
                m.invoke(cli, request);
                return null;
            } catch (InvocationTargetException ite) {
                Throwable cause = ite.getCause();
                if (cause instanceof MavenCli.ExitException) {
                    return (MavenCli.ExitException) cause;
                }
                throw new RuntimeException(cause);
            }
        }

        private void injectModelProcessor(ModelProcessor processor) throws Exception {
            Field f = MavenCli.class.getDeclaredField("modelProcessor");
            f.setAccessible(true);
            f.set(cli, processor);
        }

        @Test
        void displaysHelpAndExits0WhenNoGoalsAndNoPom() throws Exception {
            System.setProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY, ".");

            // A ModelProcessor that always returns a non-existent file (simulates no POM)
            ModelProcessor mockProcessor = mock(ModelProcessor.class);
            when(mockProcessor.locatePom(any(File.class))).thenReturn(new File("nonexistent-pom.xml"));
            injectModelProcessor(mockProcessor);

            CliRequest request = new CliRequest(new String[0], null);
            request.workingDirectory = System.getProperty("user.dir");
            cli.cli(request);

            MavenCli.ExitException ex = invokeCommands(request);

            assertNotNull(ex, "Expected ExitException when no goals and no POM");
            assertEquals(0, ex.exitCode, "Expected exit code 0 (graceful help display)");
        }

        @Test
        void skipsCheckWhenAlternatePomFileSpecified() throws Exception {
            System.setProperty(MavenCli.MULTIMODULE_PROJECT_DIRECTORY, ".");

            // ModelProcessor is injected but should NOT be consulted when -f is set
            ModelProcessor mockProcessor = mock(ModelProcessor.class);
            when(mockProcessor.locatePom(any(File.class))).thenReturn(new File("nonexistent-pom.xml"));
            injectModelProcessor(mockProcessor);

            CliRequest request = new CliRequest(new String[] {"-f", "/some/other/project"}, null);
            request.workingDirectory = System.getProperty("user.dir");
            cli.cli(request);

            // Should NOT throw — the -f flag skips the POM-existence check
            MavenCli.ExitException ex = invokeCommands(request);
            assertNull(ex, "Expected no ExitException when -f/--file is specified");
        }
    }
}
