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
package org.apache.maven.it;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * Prepares the shared fixture of the gh-13762 integration tests, so that tests running at the same time in different
 * JVMs do not interfere.
 * <p>
 * The IT suite runs test classes in parallel forks ({@code its.forkCount}). {@code extractResources} does not extract
 * anything but returns the one directory below {@code target/test-classes} that all test classes share. Building the
 * fixture there, tests of different classes delete and write each other's {@code target} directories and observe each
 * other's output. Each test therefore builds its own copy.
 * <p>
 * All tests use the same probe plugins from the shared local repository. Installing them again while another JVM
 * builds with them replaces the plugin under that build. The plugins are therefore installed once, by whichever JVM
 * comes first, and again only when their sources change.
 */
final class Gh13762Fixture {

    /** The plugin projects of the fixture, which the tests resolve from the local repository. */
    private static final List<String> PLUGINS = List.of("plugin", "plugin-v4");

    private Gh13762Fixture() {}

    /** Installs a project of the fixture into the local repository, as the calling test does it. */
    @FunctionalInterface
    interface Installer {
        void install(Path project) throws Exception;
    }

    /**
     * Copies the shared fixture into a directory of its own and makes sure the probe plugins are installed.
     *
     * @param fixture the shared fixture, as returned by {@code extractResources}
     * @param installer installs a plugin project of the copy
     * @return the copy, private to the calling test
     * @throws Exception if the copy or the installation fails
     */
    static Path prepare(final Path fixture, final Installer installer) throws Exception {
        final Path copy = copyWithoutBuildOutput(fixture);
        installPluginsOnce(copy, installer);
        return copy;
    }

    private static Path copyWithoutBuildOutput(final Path fixture) throws IOException {
        final Path copy = Files.createTempDirectory(fixture.getParent(), fixture.getFileName() + "-");
        Files.walkFileTree(fixture, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(final Path dir, final BasicFileAttributes attrs)
                    throws IOException {
                if (!dir.equals(fixture) && "target".equals(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(copy.resolve(fixture.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(final Path file, final BasicFileAttributes attrs) throws IOException {
                Files.copy(file, copy.resolve(fixture.relativize(file).toString()));
                return FileVisitResult.CONTINUE;
            }
        });
        return copy;
    }

    /**
     * Installs the probe plugins unless the local repository already holds them, built from the same sources. A file
     * lock next to the plugins in the local repository coordinates the JVMs of the suite; the marker beside it records
     * the sources the installed plugins were built from. Without a configured local repository, the plugins are
     * installed every time, still one JVM at a time.
     */
    private static synchronized void installPluginsOnce(final Path copy, final Installer installer) throws Exception {
        final String localRepository = System.getProperty("maven.test.repo.local", "").trim();
        final Path coordination = localRepository.isEmpty()
                ? copy.getParent()
                : Path.of(localRepository).resolve("org/apache/maven/its/gh13762");
        Files.createDirectories(coordination);
        final Path marker = coordination.resolve("gh-13762-plugins.sha256");
        final String fingerprint = fingerprint(copy);

        try (FileChannel channel = FileChannel.open(coordination.resolve("gh-13762-plugins.lock"), CREATE, WRITE);
                FileLock ignored = channel.lock()) {
            if (!localRepository.isEmpty()
                    && Files.exists(marker)
                    && fingerprint.equals(Files.readString(marker, UTF_8))) {
                return;
            }
            for (String plugin : PLUGINS) {
                installer.install(copy.resolve(plugin));
            }
            if (!localRepository.isEmpty()) {
                Files.writeString(marker, fingerprint, UTF_8);
            }
        }
    }

    /** Hashes the POMs and sources of the plugin projects, ignoring logs and other files left by earlier runs. */
    private static String fingerprint(final Path copy) throws IOException, NoSuchAlgorithmException {
        final MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (String plugin : PLUGINS) {
            final Path project = copy.resolve(plugin);
            try (Stream<Path> files = Files.walk(project)) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(file -> isSource(project.relativize(file)))
                        .sorted()
                        .toList()) {
                    digest.update(copy.relativize(file).toString().getBytes(UTF_8));
                    digest.update(Files.readAllBytes(file));
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static boolean isSource(final Path relative) {
        return relative.toString().equals("pom.xml") || relative.startsWith("src");
    }
}
