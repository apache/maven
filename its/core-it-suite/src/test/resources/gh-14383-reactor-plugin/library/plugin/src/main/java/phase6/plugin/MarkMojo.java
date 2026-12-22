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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import phase6.lib.Lib;

@Mojo(name = "mark", defaultPhase = LifecyclePhase.GENERATE_RESOURCES, threadSafe = true)
public class MarkMojo extends AbstractMojo {
    private final Lib lib = new Lib();

    @Parameter(defaultValue = "${project.build.directory}", required = true)
    private File outputDirectory;

    @Parameter(defaultValue = "phase6-marker")
    private String markerName;

    @Override
    public void execute() throws MojoExecutionException {
        if (!lib.message().startsWith("lib-")) {
            throw new MojoExecutionException("bad lib");
        }
        Path directory = outputDirectory.toPath();
        Path marker = directory.resolve(markerName + ".txt");
        try {
            Files.createDirectories(directory);
            Files.write(marker, ("phase6-marker:" + markerName + "\n").getBytes(StandardCharsets.UTF_8));
            getLog().info("PHASE6_MARK " + markerName + " -> " + marker);
        } catch (IOException e) {
            throw new MojoExecutionException("Failed writing marker " + marker, e);
        }
    }
}
