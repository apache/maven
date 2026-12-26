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
package phase6.plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

/**
 * Writes a marker containing the plugin build id so tests can distinguish fresh, stale and missing artifacts.
 */
@Mojo(name = "mark", defaultPhase = LifecyclePhase.COMPILE, threadSafe = true)
public class MarkMojo extends AbstractMojo {

    @Parameter(defaultValue = "${project.build.directory}/audit-marker", required = true)
    private File outputDirectory;

    @Parameter(defaultValue = "phase6-marker")
    private String markerName;

    @Parameter
    private File releaseFile;

    @Override
    public void execute() throws MojoExecutionException {
        String buildId = loadBuildId();
        ClassLoader realmLoader = MarkMojo.class.getClassLoader();
        getLog().info("PHASE6_REALM loader=" + System.identityHashCode(realmLoader)
                + " hasRelease=" + java.util.Arrays.stream(MarkMojo.class.getDeclaredFields())
                        .anyMatch(field -> field.getName().equals("releaseFile"))
                + " fields=" + java.util.Arrays.stream(MarkMojo.class.getDeclaredFields())
                        .map(java.lang.reflect.Field::getName)
                        .sorted()
                        .toList());
        Path directory = outputDirectory.toPath();
        Path marker = directory.resolve(markerName + ".txt");
        try {
            Files.createDirectories(directory);
            Files.write(
                    marker,
                    ("marker=" + markerName + "|build=" + buildId + "\n").getBytes(StandardCharsets.UTF_8));
            getLog().info("PHASE6_MARK " + markerName + " build=" + buildId + " -> " + marker);
            if (releaseFile != null) {
                Files.createDirectories(releaseFile.toPath().toAbsolutePath().getParent());
                Files.write(releaseFile.toPath(), "released\n".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Failed writing marker " + marker, e);
        }
    }

    private String loadBuildId() throws MojoExecutionException {
        try (InputStream in = MarkMojo.class.getClassLoader().getResourceAsStream("phase6-build.properties")) {
            Properties p = new Properties();
            if (in != null) {
                p.load(in);
            }
            return p.getProperty("build.id", "unknown");
        } catch (IOException e) {
            throw new MojoExecutionException("Failed reading phase6-build.properties", e);
        }
    }
}
