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
package org.apache.maven.impl;

import java.util.Collection;

import org.apache.maven.api.ProducedArtifact;
import org.apache.maven.api.RemoteRepository;
import org.apache.maven.api.annotations.Nonnull;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.services.ArtifactDeployer;
import org.apache.maven.api.services.ArtifactDeployerException;
import org.apache.maven.api.services.ArtifactDeployerRequest;
import org.apache.maven.api.services.Result;
import org.eclipse.aether.deployment.DeployRequest;
import org.eclipse.aether.deployment.DeploymentException;

import static java.util.Objects.requireNonNull;

/**
 * Implementation of {@link ArtifactDeployer} service.
 */
@Named
@Singleton
public class DefaultArtifactDeployer implements ArtifactDeployer {

    @Override
    public void deploy(@Nonnull ArtifactDeployerRequest request) {
        requireNonNull(request, "request");
        InternalSession session = InternalSession.from(request.getSession());
        RequestTraceHelper.ResolverTrace trace = RequestTraceHelper.enter(session, request);
        try {
            session.request(request, this::doDeploy);
        } finally {
            RequestTraceHelper.exit(trace);
        }
    }

    private Result<ArtifactDeployerRequest> doDeploy(ArtifactDeployerRequest request) {
        InternalSession session = InternalSession.from(request.getSession());
        Collection<ProducedArtifact> artifacts = requireNonNull(request.getArtifacts(), "request.artifacts");
        RemoteRepository repository = requireNonNull(request.getRepository(), "request.repository");
        org.apache.maven.api.services.RequestTrace trace = RequestTraceHelper.getCurrentTrace(session);
        try {
            // the resolver uses the repository as is, so the session's credentials and proxy have to be applied here
            DeployRequest deployRequest = new DeployRequest()
                    .setRepository(session.getRepositorySystem()
                            .newDeploymentRepository(session.getSession(), session.toRepository(repository)))
                    .setArtifacts(session.toArtifacts(artifacts))
                    .setTrace(RequestTraceHelper.toResolver(trace));

            session.getRepositorySystem().deploy(session.getSession(), deployRequest);
        } catch (DeploymentException e) {
            throw new ArtifactDeployerException("Unable to deploy artifacts", e);
        }
        return () -> request;
    }
}
