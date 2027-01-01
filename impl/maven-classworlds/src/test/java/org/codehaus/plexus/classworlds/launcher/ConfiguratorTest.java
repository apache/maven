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
package org.codehaus.plexus.classworlds.launcher;

/*
 * Copyright 2001-2006 Codehaus Foundation.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import org.codehaus.plexus.classworlds.AbstractClassWorldsTestCase;
import org.codehaus.plexus.classworlds.ClassWorld;
import org.codehaus.plexus.classworlds.TestUtil;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.codehaus.plexus.classworlds.realm.DuplicateRealmException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ConfiguratorTest extends AbstractClassWorldsTestCase {
    private Launcher launcher;
    private Configurator configurator;

    @BeforeEach
    public void setUp() {
        this.launcher = new Launcher();
        this.configurator = new Configurator(this.launcher);
    }

    @AfterEach
    public void tearDown() {
        this.launcher = null;
        this.configurator = null;
        System.getProperties().remove("set.using.existent");
        System.getProperties().remove("set.using.default");
        System.getProperties().remove("set.using.nonexistent");
        System.getProperties().remove("set.using.nonexistent.default");
        System.getProperties().remove("set.using.missing");
        System.getProperties().remove("set.using.filtered.default");
    }

    @Test
    void testConfigureNonexistent() throws Exception {
        try {
            this.configurator.configure(getConfigPath("notfound.conf"));
            fail("throw FileNotFoundException");
        } catch (FileNotFoundException e) {
            // expected and correct
        }
    }

    @Test
    void testConfigureDuplicateMain() throws Exception {
        try {
            this.configurator.configure(getConfigPath("dupe-main.conf"));
            fail("throw ConfigurationException");
        } catch (ConfigurationException e) {
            // expected and correct
            assertTrue(e.getMessage().startsWith("Duplicate main"));
        }
    }

    @Test
    void testConfigureDuplicateRealm() throws Exception {
        try {
            this.configurator.configure(getConfigPath("dupe-realm.conf"));
            fail("throw DuplicateRealmException");
        } catch (DuplicateRealmException e) {
            // expected and correct
            assertEquals("dupe.realm", e.getId());
        }
    }

    @Test
    void testConfigureEarlyImport() throws Exception {
        try {
            this.configurator.configure(getConfigPath("early-import.conf"));
            fail("throw ConfigurationException");
        } catch (ConfigurationException e) {
            // expected and correct
            assertTrue(e.getMessage().startsWith("Unhandled import"));
        }
    }

    @Test
    void testConfigureRealmSyntax() throws Exception {
        try {
            this.configurator.configure(getConfigPath("realm-syntax.conf"));
            fail("throw ConfigurationException");
        } catch (ConfigurationException e) {
            // expected and correct
            assertTrue(e.getMessage().startsWith("Invalid realm"));
        }
    }

    @Test
    void testConfigureValid() throws Exception {
        this.configurator.configure(getConfigPath("valid.conf"));

        assertEquals("org.apache.maven.app.App", this.launcher.getMainClassName());

        assertEquals("maven", this.launcher.getMainRealmName());

        ClassWorld world = this.launcher.getWorld();

        Collection<ClassRealm> realms = world.getRealms();

        assertEquals(4, realms.size());

        assertNotNull(world.getRealm("ant"));
        assertNotNull(world.getRealm("maven"));
        assertNotNull(world.getRealm("xml"));

        ClassRealm antRealm = world.getRealm("ant");
        ClassRealm mavenRealm = world.getRealm("maven");
        ClassRealm xmlRealm = world.getRealm("xml");
        ClassRealm globRealm = world.getRealm("glob");

        assertSame(null, antRealm.getImportClassLoader("org.apache.tools.Ant"));

        // Ant has dependency to xerces:xercesImpl (test)
        assertSame(null, antRealm.getImportClassLoader("org.xml.sax.SAXException"));

        assertSame(xmlRealm, antRealm.getImportClassLoader("jakarta.xml.bind.JAXBException"));

        assertSame(null, mavenRealm.getImportClassLoader("org.apache.maven.app.App"));

        assertSame(xmlRealm, mavenRealm.getImportClassLoader("jakarta.xml.bind.JAXBException"));

        URL[] urls = globRealm.getURLs();

        assertArrayContains(urls, TestUtil.getTestResourceUrl("nested.jar"));
        assertArrayContains(urls, TestUtil.getTestResourceUrl("a.jar"));
        assertArrayContains(urls, TestUtil.getTestResourceUrl("b.jar"));
        assertArrayContains(urls, TestUtil.getTestResourceUrl("c.jar"));
    }

    @Test
    void testConfigureOptionallyNonExistent() throws Exception {
        this.configurator.configure(getConfigPath("optionally-nonexistent.conf"));

        assertEquals("org.apache.maven.app.App", this.launcher.getMainClassName());

        assertEquals("opt", this.launcher.getMainRealmName());

        ClassWorld world = this.launcher.getWorld();

        Collection<ClassRealm> realms = world.getRealms();

        assertEquals(1, realms.size());

        assertNotNull(world.getRealm("opt"));

        ClassRealm optRealm = world.getRealm("opt");

        URL[] urls = optRealm.getURLs();

        assertEquals(0, urls.length, "no urls");
    }

    @Test
    void testConfigureOptionallyExistent() throws Exception {
        this.configurator.configure(getConfigPath("optionally-existent.conf"));

        assertEquals("org.apache.maven.app.App", this.launcher.getMainClassName());

        assertEquals("opt", this.launcher.getMainRealmName());

        ClassWorld world = this.launcher.getWorld();

        Collection<ClassRealm> realms = world.getRealms();

        assertEquals(1, realms.size());

        assertNotNull(world.getRealm("opt"));

        ClassRealm optRealm = world.getRealm("opt");

        URL[] urls = optRealm.getURLs();

        assertEquals(1, urls.length, "one url");

        assertSame(null, optRealm.getImportClassLoader("jakarta.xml.bind.JAXBException"));
    }

    @Test
    void testConfigureUnhandled() throws Exception {
        try {
            this.configurator.configure(getConfigPath("unhandled.conf"));
            fail("throw ConfigurationException");
        } catch (ConfigurationException e) {
            // expected and correct
            assertTrue(e.getMessage().startsWith("Unhandled configuration"));
        }
    }

    @Test
    void testSetUsingExistent() throws Exception {
        assertNull(System.getProperty("set.using.existent"));

        this.configurator.configure(getConfigPath("set-using-existent.conf"));

        assertEquals("testSetUsingExistent", System.getProperty("set.using.existent"));
    }

    @Test
    void testSetUsingNonExistent() throws Exception {
        assertNull(System.getProperty("set.using.nonexistent"));

        this.configurator.configure(getConfigPath("set-using-nonexistent.conf"));

        assertNull(System.getProperty("set.using.nonexistent"));
    }

    @Test
    void testSetUsingNonExistentDefault() throws Exception {
        assertNull(System.getProperty("set.using.nonexistent.default"));

        this.configurator.configure(getConfigPath("set-using-nonexistent.conf"));

        assertEquals("testSetUsingNonExistentDefault", System.getProperty("set.using.nonexistent.default"));
    }

    @Test
    void testSetUsingNonExistentOverride() throws Exception {
        assertNull(System.getProperty("set.using.default"));
        System.setProperty("set.using.default", "testSetUsingNonExistentOverride");

        this.configurator.configure(getConfigPath("set-using-nonexistent.conf"));

        assertEquals("testSetUsingNonExistentOverride", System.getProperty("set.using.default"));
    }

    @Test
    void testSetUsingExistentOverride() throws Exception {
        assertNull(System.getProperty("set.using.existent"));
        System.setProperty("set.using.existent", "testSetUsingExistentOverride");

        this.configurator.configure(getConfigPath("set-using-existent.conf"));

        assertEquals("testSetUsingExistentOverride", System.getProperty("set.using.existent"));
    }

    @Test
    void testSetUsingExistentDefault() throws Exception {
        assertNull(System.getProperty("set.using.default"));

        this.configurator.configure(getConfigPath("set-using-existent.conf"));

        assertEquals("testSetUsingExistentDefault", System.getProperty("set.using.default"));
    }

    @Test
    void testSetUsingMissingDefault() throws Exception {
        assertNull(System.getProperty("set.using.missing"));

        this.configurator.configure(getConfigPath("set-using-missing.conf"));

        assertEquals("testSetUsingMissingDefault", System.getProperty("set.using.missing"));
    }

    @Test
    void testSetUsingMissingOverride() throws Exception {
        assertNull(System.getProperty("set.using.missing"));
        System.setProperty("set.using.missing", "testSetUsingMissingOverride");

        this.configurator.configure(getConfigPath("set-using-missing.conf"));

        assertEquals("testSetUsingMissingOverride", System.getProperty("set.using.missing"));
    }

    @Test
    void testSetUsingFilteredDefault() throws Exception {
        assertNull(System.getProperty("set.using.filtered.default"));

        this.configurator.configure(getConfigPath("set-using-missing.conf"));

        assertEquals(System.getProperty("user.home") + "/m2", System.getProperty("set.using.filtered.default"));
    }

    @Test
    void testFromFromFrom() throws Exception {
        this.configurator.configure(getConfigPath("valid-from-from-from.conf"));

        assertEquals("com.from.from.from.Main", this.launcher.getMainClassName());

        assertEquals("from", this.launcher.getMainRealmName());

        ClassWorld world = this.launcher.getWorld();

        ClassRealm antRealm = world.getRealm("ant");
        Collection<ClassRealm> antImportRealms = antRealm.getImportRealms();
        assertEquals(1, antImportRealms.size());
        assertEquals("from", antImportRealms.stream().findFirst().get().getId());

        ClassRealm mavenRealm = world.getRealm("maven");
        Collection<ClassRealm> mavenImportRealms = mavenRealm.getImportRealms();
        assertEquals(1, mavenImportRealms.size());
        assertEquals("from", mavenImportRealms.stream().findFirst().get().getId());

        ClassRealm globRealm = world.getRealm("glob");
        Collection<ClassRealm> globImportRealms = globRealm.getImportRealms();
        assertEquals(0, globImportRealms.size());

        ClassRealm fromRealm = world.getRealm("from");
        Collection<ClassRealm> fromImportRealms = fromRealm.getImportRealms();
        assertEquals(0, fromImportRealms.size());
    }

    @Test
    void testSetWithoutClause() {
        for (String line : List.of("set foo", "set foo using", "set foo default")) {
            assertConfigurationError("Missing using or default clause (2): " + line, "[realm]", line);
        }
    }

    @Test
    void testGlobWithoutDirectory() {
        for (String line : List.of("load *.jar", "optionally *.jar", "module *.jar")) {
            assertConfigurationError("Missing directory in wildcard path (2): " + line, "[realm]", line);
        }
    }

    @Test
    void testGlobInRegularFile(@TempDir Path dir) throws Exception {
        Path file = Files.createFile(dir.resolve("plain"));

        assertThrows(FileNotFoundException.class, () -> configure("[load]", "load " + file + "/*.jar"));

        configure("[optionally]", "optionally " + file + "/*.jar");
        assertEquals(0, this.launcher.getWorld().getRealm("optionally").getURLs().length);
    }

    @Test
    void testLoadBeforeFirstRealm() {
        for (String line : List.of("load ${basedir}", "load ${basedir}/*.xml", "load file:/some.jar")) {
            assertConfigurationError("Unhandled load (1): " + line, line, "[realm]");
        }
    }

    @Test
    void testOptionallyBeforeFirstRealm() {
        for (String line :
                List.of("optionally ${basedir}", "optionally ${basedir}/*.xml", "optionally file:/some.jar")) {
            assertConfigurationError("Unhandled optionally (1): " + line, line, "[realm]");
        }
    }

    @Test
    void testGlobMatchesInFileNameOrder(@TempDir Path dir) throws Exception {
        // "Z" sorts before "a" by name, but not in the listing of a case-insensitive file system
        List<String> sorted = List.of("Z.jar", "a.jar", "b.jar", "c.jar", "d.jar", "e.jar", "f.jar", "g.jar");
        for (String name : sorted) {
            Files.createFile(dir.resolve(name));
        }

        for (String directive : List.of("load", "optionally")) {
            configure("[" + directive + "]", directive + " " + dir + "/*.jar");
            URL[] urls = this.launcher.getWorld().getRealm(directive).getURLs();
            assertEquals(
                    sorted,
                    Arrays.stream(urls)
                            .map(url -> new File(url.getPath()).getName())
                            .toList(),
                    directive);
        }

        new ConfigurationParser(this.configurator, System.getProperties()).moduleGlob(dir + "/*.jar");
        assertEquals(
                sorted,
                this.configurator.getModulePaths().stream()
                        .map(path -> path.getFileName().toString())
                        .toList());
    }

    private void configure(String... lines) throws Exception {
        this.configurator.configure(
                new ByteArrayInputStream(String.join("\n", lines).getBytes(StandardCharsets.UTF_8)));
    }

    private void assertConfigurationError(String message, String... lines) {
        setUp();
        ConfigurationException e = assertThrows(ConfigurationException.class, () -> configure(lines));
        assertEquals(message, e.getMessage());
    }

    private FileInputStream getConfigPath(String name) throws Exception {
        return new FileInputStream(new File(new File(TestUtil.getBasedir(), "src/test/test-data"), name));
    }

    private void assertArrayContains(URL[] array, URL url) {
        for (URL value : array) {
            if (url.equals(value)) {
                return;
            }
        }
        fail("URL (" + url + ") not found in array of URLs");
    }
}
