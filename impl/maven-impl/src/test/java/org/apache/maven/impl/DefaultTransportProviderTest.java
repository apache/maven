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

import java.util.List;

import org.apache.maven.api.services.TransportProviderException;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.spi.connector.transport.Transporter;
import org.eclipse.aether.spi.connector.transport.TransporterProvider;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DefaultTransportProviderTest {

    @Test
    void blockedMirrorIsRefused() throws Exception {
        TransporterProvider transporterProvider = mock(TransporterProvider.class);
        // without the check, the provider would hand out this transporter for the blocked repository
        when(transporterProvider.newTransporter(any(), any())).thenReturn(mock(Transporter.class));
        RemoteRepository original = new RemoteRepository.Builder("config", "default", "http://example.com/").build();
        RemoteRepository blocker = new RemoteRepository.Builder(
                        "maven-default-http-blocker", "default", "http://0.0.0.0/")
                .setBlocked(true)
                .setMirroredRepositories(List.of(original))
                .build();

        TransportProviderException e = assertThrows(
                TransportProviderException.class,
                () -> new DefaultTransportProvider(transporterProvider)
                        .transport(mock(InternalSession.class), new DefaultRemoteRepository(blocker)));

        assertTrue(e.getMessage().startsWith("Blocked mirror for repositories: "), e.getMessage());
        assertTrue(e.getMessage().contains("config"), e.getMessage());
        verify(transporterProvider, never()).newTransporter(any(), any());
    }

    @Test
    void blockedRepositoryIsRefused() throws Exception {
        TransporterProvider transporterProvider = mock(TransporterProvider.class);
        // without the check, the provider would hand out this transporter for the blocked repository
        when(transporterProvider.newTransporter(any(), any())).thenReturn(mock(Transporter.class));
        RemoteRepository blocked = new RemoteRepository.Builder("config", "default", "http://example.com/")
                .setBlocked(true)
                .build();

        TransportProviderException e = assertThrows(
                TransportProviderException.class,
                () -> new DefaultTransportProvider(transporterProvider)
                        .transport(mock(InternalSession.class), new DefaultRemoteRepository(blocked)));

        assertTrue(e.getMessage().startsWith("Blocked repository: "), e.getMessage());
        verify(transporterProvider, never()).newTransporter(any(), any());
    }

    @Test
    void unblockedRepositoryGetsTransport() throws Exception {
        TransporterProvider transporterProvider = mock(TransporterProvider.class);
        InternalSession session = mock(InternalSession.class);
        RepositorySystemSession repositorySession = mock(RepositorySystemSession.class);
        when(session.getSession()).thenReturn(repositorySession);
        RemoteRepository repository = new RemoteRepository.Builder("config", "default", "https://example.com/").build();
        when(transporterProvider.newTransporter(repositorySession, repository)).thenReturn(mock(Transporter.class));

        assertNotNull(new DefaultTransportProvider(transporterProvider)
                .transport(session, new DefaultRemoteRepository(repository)));
    }
}
