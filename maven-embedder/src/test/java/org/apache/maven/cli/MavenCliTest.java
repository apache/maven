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

import javax.inject.Named;
import javax.inject.Singleton;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

import com.google.inject.AbstractModule;
import org.apache.commons.cli.ParseException;
import org.apache.maven.Maven;
import org.apache.maven.eventspy.internal.EventSpyDispatcher;
import org.apache.maven.extension.internal.CoreExtensionEntry;
import org.apache.maven.shared.utils.logging.MessageUtils;
import org.apache.maven.toolchain.building.ToolchainsBuildingRequest;
import org.apache.maven.toolchain.building.ToolchainsBuildingResult;
import org.codehaus.plexus.DefaultContainerConfiguration;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusConstants;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.classworlds.ClassWorld;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.sonatype.plexus.components.cipher.DefaultPlexusCipher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    @Test
    public void testStyleColors() throws Exception {
        assumeTrue(MessageUtils.isColorEnabled(), "ANSI not supported");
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
     * MNG-14185: when core extensions are loaded from {@code .mvn/extensions.xml}, Maven builds the container on a
     * {@code maven.ext} realm. A core extension realm must be able to see that realm, otherwise every
     * {@code PlexusContainer.lookup()} made with the extension realm as the context realm fails with a
     * {@code ComponentLookupException} because realm visibility filtering hides all components scanned through
     * {@code maven.ext}.
     */
    @Test
    public void testCoreExtensionRealmSeesContainerRealm() throws Exception {
        ClassWorld classWorld =
                new ClassWorld("plexus.core", Thread.currentThread().getContextClassLoader());
        ClassRealm coreRealm = classWorld.getClassRealm("plexus.core");

        ClassRealm extensionRealm = classWorld.newRealm("coreExtension>test:test:1.0", null);
        extensionRealm.setParentRealm(coreRealm);

        CoreExtensionEntry entry =
                new CoreExtensionEntry(extensionRealm, Collections.emptySet(), Collections.emptySet());

        ClassRealm containerRealm = invokeSetupContainerRealm(
                classWorld, coreRealm, Collections.emptyList(), Collections.singletonList(entry));

        assertEquals("maven.ext", containerRealm.getId());
        assertTrue(
                extensionRealm.getImportRealms().contains(containerRealm),
                "core extension realm must import the container realm so Plexus lookups from the extension "
                        + "can see components scanned through maven.ext (MNG-14185)");
    }

    /**
     * MNG-14185: end-to-end form of {@link #testCoreExtensionRealmSeesContainerRealm()}: a component scanned through
     * the {@code maven.ext} container realm must be lookable up with a core extension realm as the context realm,
     * exactly like it is when the same extension is loaded with {@code -Dmaven.ext.class.path}.
     */
    @Test
    public void testCoreExtensionCanLookupContainerComponents() throws Exception {
        ClassWorld classWorld =
                new ClassWorld("plexus.core", Thread.currentThread().getContextClassLoader());
        ClassRealm coreRealm = classWorld.getClassRealm("plexus.core");

        ClassRealm extensionRealm = classWorld.newRealm("coreExtension>test:test:1.0", null);
        extensionRealm.setParentRealm(coreRealm);

        CoreExtensionEntry entry =
                new CoreExtensionEntry(extensionRealm, Collections.emptySet(), Collections.emptySet());

        // NOTE: extClassPath is deliberately empty here. Like Maven core components in production (which live on
        // the plexus.core parent realm, not on maven.ext's own URLs), the test component class is reached through
        // the parent realm, so the container scans and binds the very same Class object this test looks up.
        // Putting the test classes on maven.ext itself would make it load a second copy of the class and the
        // lookup key would never match the scanned binding.
        ClassRealm containerRealm = invokeSetupContainerRealm(
                classWorld, coreRealm, Collections.emptyList(), Collections.singletonList(entry));

        DefaultPlexusContainer container = new DefaultPlexusContainer(
                new DefaultContainerConfiguration()
                        .setClassWorld(classWorld)
                        .setRealm(containerRealm)
                        .setClassPathScanning(PlexusConstants.SCANNING_INDEX)
                        .setAutoWiring(true)
                        .setJSR250Lifecycle(true)
                        .setName("maven"),
                new AbstractModule() {
                    @Override
                    protected void configure() {
                        // Fully-qualified slf4j names (no imports): upstream maven-3.9.x adds an import in
                        // this same block, and two different insertions at the same anchor would conflict.
                        bind(org.slf4j.ILoggerFactory.class).toInstance(org.slf4j.LoggerFactory.getILoggerFactory());
                    }
                });
        // like MavenCli.container(): use the TCCL exclusively for lookups
        container.setLookupRealm(null);
        // the lookup below must resolve through the TCCL (the extension realm), not a fixed realm
        assertNull(container.getLookupRealm());

        ClassLoader oldTccl = Thread.currentThread().getContextClassLoader();
        try {
            // control: the component is visible from the container realm itself ...
            Thread.currentThread().setContextClassLoader(containerRealm);
            CoreExtensionLookupTestComponent fromContainer = container.lookup(CoreExtensionLookupTestComponent.class);
            assertNotNull(fromContainer);
            // ... and, with the MNG-14185 fix, also from a core extension realm
            Thread.currentThread().setContextClassLoader(extensionRealm);
            CoreExtensionLookupTestComponent component = container.lookup(CoreExtensionLookupTestComponent.class);
            assertNotNull(component);
        } finally {
            Thread.currentThread().setContextClassLoader(oldTccl);
            container.dispose();
        }
    }

    private ClassRealm invokeSetupContainerRealm(
            ClassWorld classWorld, ClassRealm coreRealm, List<File> extClassPath, List<CoreExtensionEntry> extensions)
            throws Exception {
        // setupContainerRealm logs via the instance slf4jLogger, which is only initialized by doMain();
        // a bare new MavenCli() leaves it null, so point it at a real logger first.
        Field slf4jLoggerField = MavenCli.class.getDeclaredField("slf4jLogger");
        slf4jLoggerField.setAccessible(true);
        slf4jLoggerField.set(cli, org.slf4j.LoggerFactory.getLogger(MavenCli.class));
        Method setupContainerRealm = MavenCli.class.getDeclaredMethod(
                "setupContainerRealm", ClassWorld.class, ClassRealm.class, List.class, List.class);
        setupContainerRealm.setAccessible(true);
        return (ClassRealm) setupContainerRealm.invoke(cli, classWorld, coreRealm, extClassPath, extensions);
    }

    /**
     * Minimal component used by {@link #testCoreExtensionCanLookupContainerComponents()} to prove that a component
     * scanned through the {@code maven.ext} container realm can be looked up from a core extension realm. It is
     * listed in the test {@code META-INF/sisu/javax.inject.Named} index so the container's index scanning finds it.
     */
    @Named
    @Singleton
    public static class CoreExtensionLookupTestComponent {}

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

        // when
        try {
            cli.cli(cliRequest);
        } catch (MavenCli.ExitException exitException) {
            // expected
        } finally {
            // restore sysout
            System.setOut(oldOut);
        }
        String versionOut = new String(systemOut.toByteArray(), StandardCharsets.UTF_8);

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
        request.rootDirectory = Paths.get("myRootDirectory");
        request.topDirectory = Paths.get("myTopDirectory");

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
}
