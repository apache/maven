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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;

import org.apache.maven.api.RemoteRepository;
import org.apache.maven.api.Session;
import org.apache.maven.api.di.Inject;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.services.RepositoryFactory;
import org.apache.maven.api.services.Transport;
import org.apache.maven.api.services.TransportProvider;
import org.apache.maven.api.services.TransportProviderException;
import org.eclipse.aether.repository.RemoteRepository.Intent;
import org.eclipse.aether.spi.connector.transport.TransporterProvider;
import org.eclipse.aether.transfer.NoTransporterException;

import static java.util.Objects.requireNonNull;

@Named
@Singleton
public class DefaultTransportProvider implements TransportProvider {
    private final TransporterProvider transporterProvider;

    @Inject
    public DefaultTransportProvider(TransporterProvider transporterProvider) {
        this.transporterProvider = requireNonNull(transporterProvider);
    }

    @Override
    public Transport transport(Session session, RemoteRepository repository) {
        org.eclipse.aether.repository.RemoteRepository repo = ((DefaultRemoteRepository) repository).getRepository();
        // Use the same configuration path as explicitly aggregated repositories.
        // Do not allow mirror selection to replace a repository that is already blocked.
        if (!repo.isBlocked() && repo.getIntent() == Intent.BARE) {
            RemoteRepository configured = session.getService(RepositoryFactory.class)
                    .aggregate(session, List.of(), List.of(repository), true)
                    .get(0);
            repo = ((DefaultRemoteRepository) configured).getRepository();
        }
        // Transporters do not check the blocked flag (the repository connector does), so a blocked mirror such as
        // the default external:http:* blocker must be refused here; mirrors the connector's messages.
        if (repo.isBlocked()) {
            if (repo.getMirroredRepositories().isEmpty()) {
                throw new TransportProviderException("Blocked repository: " + repo, null);
            } else {
                throw new TransportProviderException(
                        "Blocked mirror for repositories: " + repo.getMirroredRepositories(), null);
            }
        }
        try {
            URI baseURI = new URI(repo.getUrl());
            return new DefaultTransport(
                    baseURI,
                    transporterProvider.newTransporter(
                            InternalSession.from(session).getSession(), repo));
        } catch (URISyntaxException e) {
            throw new TransportProviderException("Remote repository URL invalid", e);
        } catch (NoTransporterException e) {
            throw new TransportProviderException("Unsupported remote repository", e);
        }
    }
}
