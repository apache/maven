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
package org.apache.maven.repository;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.repository.ArtifactRepository;

/**
 *
 *
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public class MetadataResolutionRequest {
    private MavenArtifactMetadata mad;

    private String scope;

    // Needs to go away
    private Set<Artifact> artifactDependencies;

    private ArtifactRepository localRepository;

    private List<ArtifactRepository> remoteRepositories;

    // This is like a filter but overrides all transitive versions
    private Map managedVersionMap;

    /** result type - flat list; the default */
    private boolean asList = true;

    /** result type - dirty tree */
    private boolean asDirtyTree = false;

    /** result type - resolved tree */
    private boolean asResolvedTree = false;

    /** result type - graph */
    private boolean asGraph = false;

    public MetadataResolutionRequest() {}

    public MetadataResolutionRequest(
            MavenArtifactMetadata md, ArtifactRepository localRepository, List<ArtifactRepository> remoteRepositories) {
        this.mad = md;
        this.localRepository = localRepository;
        this.remoteRepositories = remoteRepositories;
    }

    @Deprecated(forRemoval = true)
    public MavenArtifactMetadata getArtifactMetadata() {
        return mad;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setArtifactMetadata(MavenArtifactMetadata md) {
        this.mad = md;

        return this;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setArtifactDependencies(Set<Artifact> artifactDependencies) {
        this.artifactDependencies = artifactDependencies;

        return this;
    }

    @Deprecated(forRemoval = true)
    public Set<Artifact> getArtifactDependencies() {
        return artifactDependencies;
    }

    @Deprecated(forRemoval = true)
    public ArtifactRepository getLocalRepository() {
        return localRepository;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setLocalRepository(ArtifactRepository localRepository) {
        this.localRepository = localRepository;

        return this;
    }

    /**
     * @deprecated instead use {@link #getRemoteRepositories()}
     */
    @Deprecated(forRemoval = true)
    public List<ArtifactRepository> getRemoteRepostories() {
        return remoteRepositories;
    }

    @Deprecated(forRemoval = true)
    public List<ArtifactRepository> getRemoteRepositories() {
        return getRemoteRepostories();
    }

    /**
     * @deprecated instead use {@link #setRemoteRepositories(List)}
     */
    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setRemoteRepostories(List<ArtifactRepository> remoteRepositories) {
        this.remoteRepositories = remoteRepositories;

        return this;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setRemoteRepositories(List<ArtifactRepository> remoteRepositories) {
        return setRemoteRepostories(remoteRepositories);
    }

    @Deprecated(forRemoval = true)
    public Map getManagedVersionMap() {
        return managedVersionMap;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setManagedVersionMap(Map managedVersionMap) {
        this.managedVersionMap = managedVersionMap;

        return this;
    }

    @Override
    @Deprecated(forRemoval = true)
    public String toString() {
        StringBuilder sb = new StringBuilder()
                .append("REQUEST: ")
                .append("\n")
                .append("artifact: ")
                .append(mad)
                .append("\n")
                .append(artifactDependencies)
                .append("\n")
                .append("localRepository: ")
                .append(localRepository)
                .append("\n")
                .append("remoteRepositories: ")
                .append(remoteRepositories)
                .append("\n");

        return sb.toString();
    }

    @Deprecated(forRemoval = true)
    public boolean isAsList() {
        return asList;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setAsList(boolean asList) {
        this.asList = asList;
        return this;
    }

    @Deprecated(forRemoval = true)
    public boolean isAsDirtyTree() {
        return asDirtyTree;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setAsDirtyTree(boolean asDirtyTree) {
        this.asDirtyTree = asDirtyTree;
        return this;
    }

    @Deprecated(forRemoval = true)
    public boolean isAsResolvedTree() {
        return asResolvedTree;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setAsResolvedTree(boolean asResolvedTree) {
        this.asResolvedTree = asResolvedTree;
        return this;
    }

    @Deprecated(forRemoval = true)
    public boolean isAsGraph() {
        return asGraph;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setAsGraph(boolean asGraph) {
        this.asGraph = asGraph;
        return this;
    }

    @Deprecated(forRemoval = true)
    public MetadataResolutionRequest setScope(String scope) {
        this.scope = scope;
        return this;
    }

    @Deprecated(forRemoval = true)
    public String getScope() {
        return scope;
    }
}
