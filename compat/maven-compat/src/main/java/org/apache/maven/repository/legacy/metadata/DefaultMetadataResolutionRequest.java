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
package org.apache.maven.repository.legacy.metadata;

import java.util.List;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.artifact.repository.DefaultRepositoryRequest;
import org.apache.maven.artifact.repository.RepositoryRequest;
import org.apache.maven.artifact.resolver.ArtifactResolutionRequest;

/**
 * Forms a request to retrieve artifact metadata.
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public class DefaultMetadataResolutionRequest implements MetadataResolutionRequest {

    private Artifact artifact;

    private boolean resolveManagedVersions;

    private RepositoryRequest repositoryRequest;

    public DefaultMetadataResolutionRequest() {
        repositoryRequest = new DefaultRepositoryRequest();
    }

    public DefaultMetadataResolutionRequest(RepositoryRequest repositoryRequest) {
        this.repositoryRequest = new DefaultRepositoryRequest(repositoryRequest);
    }

    public DefaultMetadataResolutionRequest(ArtifactResolutionRequest resolutionRequest) {
        this.repositoryRequest = new DefaultRepositoryRequest(resolutionRequest);
    }

    @Override
    @Deprecated(forRemoval = true)
    public Artifact getArtifact() {
        return artifact;
    }

    @Override
    @Deprecated(forRemoval = true)
    public DefaultMetadataResolutionRequest setArtifact(Artifact artifact) {
        this.artifact = artifact;

        return this;
    }

    @Override
    @Deprecated(forRemoval = true)
    public ArtifactRepository getLocalRepository() {
        return repositoryRequest.getLocalRepository();
    }

    @Override
    @Deprecated(forRemoval = true)
    public DefaultMetadataResolutionRequest setLocalRepository(ArtifactRepository localRepository) {
        repositoryRequest.setLocalRepository(localRepository);

        return this;
    }

    @Override
    @Deprecated(forRemoval = true)
    public List<ArtifactRepository> getRemoteRepositories() {
        return repositoryRequest.getRemoteRepositories();
    }

    @Override
    @Deprecated(forRemoval = true)
    public DefaultMetadataResolutionRequest setRemoteRepositories(List<ArtifactRepository> remoteRepositories) {
        repositoryRequest.setRemoteRepositories(remoteRepositories);

        return this;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean isResolveManagedVersions() {
        return resolveManagedVersions;
    }

    @Override
    @Deprecated(forRemoval = true)
    public DefaultMetadataResolutionRequest setResolveManagedVersions(boolean resolveManagedVersions) {
        this.resolveManagedVersions = resolveManagedVersions;

        return this;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean isOffline() {
        return repositoryRequest.isOffline();
    }

    @Override
    @Deprecated(forRemoval = true)
    public DefaultMetadataResolutionRequest setOffline(boolean offline) {
        repositoryRequest.setOffline(offline);

        return this;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean isForceUpdate() {
        return repositoryRequest.isForceUpdate();
    }

    @Override
    @Deprecated(forRemoval = true)
    public DefaultMetadataResolutionRequest setForceUpdate(boolean forceUpdate) {
        repositoryRequest.setForceUpdate(forceUpdate);

        return this;
    }
}
