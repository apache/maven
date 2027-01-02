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
package org.apache.maven.artifact.repository.metadata;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.repository.ArtifactRepository;

/**
 * Metadata for the artifact version directory of the repository.
 *
 * TODO split instantiation (versioning, plugin mappings) from definition
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public class SnapshotArtifactRepositoryMetadata extends AbstractRepositoryMetadata {
    private Artifact artifact;

    public SnapshotArtifactRepositoryMetadata(Artifact artifact) {
        super(createMetadata(artifact, null));
        this.artifact = artifact;
    }

    public SnapshotArtifactRepositoryMetadata(Artifact artifact, Snapshot snapshot) {
        super(createMetadata(artifact, createVersioning(snapshot)));
        this.artifact = artifact;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean storedInGroupDirectory() {
        return false;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean storedInArtifactVersionDirectory() {
        return true;
    }

    @Override
    @Deprecated(forRemoval = true)
    public String getGroupId() {
        return artifact.getGroupId();
    }

    @Override
    @Deprecated(forRemoval = true)
    public String getArtifactId() {
        return artifact.getArtifactId();
    }

    @Override
    @Deprecated(forRemoval = true)
    public String getBaseVersion() {
        return artifact.getBaseVersion();
    }

    @Override
    @Deprecated(forRemoval = true)
    public Object getKey() {
        return "snapshot " + artifact.getGroupId() + ":" + artifact.getArtifactId() + ":" + artifact.getBaseVersion();
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean isSnapshot() {
        return artifact.isSnapshot();
    }

    @Override
    @Deprecated(forRemoval = true)
    public int getNature() {
        return isSnapshot() ? SNAPSHOT : RELEASE;
    }

    @Override
    @Deprecated(forRemoval = true)
    public ArtifactRepository getRepository() {
        return artifact.getRepository();
    }

    @Override
    @Deprecated(forRemoval = true)
    public void setRepository(ArtifactRepository remoteRepository) {
        artifact.setRepository(remoteRepository);
    }
}
