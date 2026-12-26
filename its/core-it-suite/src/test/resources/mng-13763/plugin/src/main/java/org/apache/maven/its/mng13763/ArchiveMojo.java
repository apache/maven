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
package org.apache.maven.its.mng13763;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

@Mojo(name = "archive", aggregator = true)
public class ArchiveMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    private File basedir;

    @Parameter(defaultValue = "${reactorProjects}", readonly = true, required = true)
    private List<MavenProject> projects;

    @Override
    public void execute() throws MojoExecutionException {
        Path target = basedir.toPath().resolve("target");
        try {
            Files.createDirectories(target);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target.resolve("contributions.zip")))) {
                for (MavenProject project : projects) {
                    if (!basedir.equals(project.getBasedir())) {
                        zip.putNextEntry(new ZipEntry(project.getArtifactId() + "/touched.txt"));
                        Files.copy(project.getBasedir().toPath().resolve("target/touched.txt"), zip);
                        zip.closeEntry();
                    }
                }
            }
        } catch (IOException e) {
            throw new MojoExecutionException("Could not archive the selected projects' contributions", e);
        }
    }
}
