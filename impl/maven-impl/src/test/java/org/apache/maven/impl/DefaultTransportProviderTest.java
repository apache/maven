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
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.api.services.RepositoryFactory;
import org.apache.maven.api.services.TransportProviderException;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.impl.UpdatePolicyAnalyzer;
import org.eclipse.aether.internal.impl.DefaultRemoteRepositoryManager;
import org.eclipse.aether.repository.Proxy;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.repository.RemoteRepository.Intent;
import org.eclipse.aether.spi.connector.checksum.ChecksumPolicyProvider;
import org.eclipse.aether.spi.connector.transport.GetTask;
import org.eclipse.aether.spi.connector.transport.Transporter;
import org.eclipse.aether.spi.connector.transport.TransporterProvider;
import org.eclipse.aether.spi.remoterepo.RepositoryKeyFunctionFactory;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.eclipse.aether.util.repository.DefaultAuthenticationSelector;
import org.eclipse.aether.util.repository.DefaultMirrorSelector;
import org.eclipse.aether.util.repository.DefaultProxySelector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.same;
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
        RemoteRepository repository = new RemoteRepository.Builder("config", "default", "https://example.com/")
                .setIntent(Intent.RESOLUTION)
                .build();
        when(transporterProvider.newTransporter(repositorySession, repository)).thenReturn(mock(Transporter.class));

        assertNotNull(new DefaultTransportProvider(transporterProvider)
                .transport(session, new DefaultRemoteRepository(repository)));
    }

    private final Proxy proxy = new Proxy(
            "http",
            "proxy.example",
            8080,
            new AuthenticationBuilder()
                    .addUsername("proxy-user")
                    .addPassword("test-password")
                    .build());

    private final DefaultRepositorySystemSession resolverSession = new DefaultRepositorySystemSession(h -> false)
            .setProxySelector(new DefaultProxySelector().add(proxy, "localhost|*.internal.example"));

    @ParameterizedTest
    @ValueSource(strings = {"http", "https"})
    void appliesSessionProxyToBareRepository(String scheme) throws Exception {
        InternalSession session = configuredSession();
        var repository = session.getService(RepositoryFactory.class)
                .createRemote("config", scheme + "://resources.example/config/");
        var effective = repositoryPassedToTransporter(session, repository);

        assertSame(proxy, effective.getProxy());
        assertSame(proxy.getAuthentication(), effective.getProxy().getAuthentication());
        assertEquals(Intent.RESOLUTION, effective.getIntent());
        assertEquals(repository.url(), effective.getUrl());
        assertNull(((DefaultRemoteRepository) repository).getRepository().getProxy());
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "rules.internal.example"})
    void honorsNonProxyHosts(String host) throws Exception {
        InternalSession session = configuredSession();
        var repository =
                session.getService(RepositoryFactory.class).createRemote("config", "https://" + host + "/config/");

        assertNull(repositoryPassedToTransporter(session, repository).getProxy());
    }

    @Test
    void usesSameRepositoryAsExplicitAggregation() throws Exception {
        var authentication =
                new AuthenticationBuilder().addUsername("server-user").build();
        resolverSession.setAuthenticationSelector(new DefaultAuthenticationSelector().add("mirror", authentication));
        resolverSession.setMirrorSelector(new DefaultMirrorSelector()
                .add("mirror", "https://mirror.example/config/", "default", false, false, "config", "*"));
        InternalSession session = configuredSession();
        RepositoryFactory factory = session.getService(RepositoryFactory.class);
        var original = factory.createRemote("config", "https://resources.example/config/");
        var configured =
                factory.aggregate(session, List.of(), List.of(original), true).get(0);
        var effective = repositoryPassedToTransporter(session, original);

        assertEquals(((DefaultRemoteRepository) configured).getRepository(), effective);
        assertEquals("mirror", effective.getId());
        assertSame(authentication, effective.getAuthentication());
        assertSame(proxy, effective.getProxy());
        assertEquals(
                Intent.BARE,
                ((DefaultRemoteRepository) original).getRepository().getIntent());
    }

    @Test
    void resolvesResourcesAgainstEffectiveMirrorUrl(@TempDir Path tempDir) throws Exception {
        resolverSession.setMirrorSelector(new DefaultMirrorSelector()
                .add("mirror", "https://mirror.example/config/", "default", false, false, "config", "*"));
        InternalSession session = configuredSession();
        var repository =
                session.getService(RepositoryFactory.class).createRemote("config", "https://resources.example/config/");
        TransporterProvider transporterProvider = mock(TransporterProvider.class);
        Transporter transporter = mock(Transporter.class);
        when(transporterProvider.newTransporter(same(resolverSession), any())).thenReturn(transporter);

        try (var transport = new DefaultTransportProvider(transporterProvider).transport(session, repository)) {
            assertTrue(transport.get(URI.create("checkstyle.xml"), tempDir.resolve("checkstyle.xml")));
        }
        ArgumentCaptor<GetTask> captor = ArgumentCaptor.forClass(GetTask.class);
        verify(transporter).get(captor.capture());
        assertEquals(
                URI.create("https://mirror.example/config/checkstyle.xml"),
                captor.getValue().getLocation());
    }

    @Test
    void rejectsHttpRepositoryBlockedBySessionMirror() throws Exception {
        resolverSession.setMirrorSelector(new DefaultMirrorSelector()
                .add("maven-default-http-blocker", "http://0.0.0.0/", "default", false, true, "external:http:*", "*"));
        InternalSession session = configuredSession();
        var repository =
                session.getService(RepositoryFactory.class).createRemote("config", "http://resources.example/config/");
        TransporterProvider transporterProvider = mock(TransporterProvider.class);

        var exception = assertThrows(
                TransportProviderException.class,
                () -> new DefaultTransportProvider(transporterProvider).transport(session, repository));
        assertTrue(exception.getMessage().startsWith("Blocked mirror for repositories: "));
        verify(transporterProvider, never()).newTransporter(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESOLUTION", "DEPLOYMENT"})
    void preservesPreparedRepositories(String intent) throws Exception {
        var prepared = new RemoteRepository.Builder("config", "default", "https://resources.example/")
                .setIntent(Intent.valueOf(intent))
                .build();
        InternalSession session = mock(InternalSession.class);
        when(session.getSession()).thenReturn(resolverSession);

        assertSame(prepared, repositoryPassedToTransporter(session, new DefaultRemoteRepository(prepared)));
        verify(session, never()).getService(RepositoryFactory.class);
    }

    private InternalSession configuredSession() {
        RepositoryKeyFunctionFactory keyFactory = mock(RepositoryKeyFunctionFactory.class);
        when(keyFactory.systemRepositoryKeyFunction(resolverSession))
                .thenReturn((repository, context) -> repository.getId());
        RepositoryFactory factory = new DefaultRepositoryFactory(new DefaultRemoteRepositoryManager(
                mock(UpdatePolicyAnalyzer.class), mock(ChecksumPolicyProvider.class), keyFactory));
        InternalSession session = mock(InternalSession.class);
        when(session.getSession()).thenReturn(resolverSession);
        when(session.getService(RepositoryFactory.class)).thenReturn(factory);
        when(session.toRepositories(anyList())).thenAnswer(invocation -> {
            List<org.apache.maven.api.RemoteRepository> repositories = invocation.getArgument(0);
            return repositories.stream()
                    .map(repository -> ((DefaultRemoteRepository) repository).getRepository())
                    .toList();
        });
        return session;
    }

    private RemoteRepository repositoryPassedToTransporter(
            InternalSession session, org.apache.maven.api.RemoteRepository repository) throws Exception {
        TransporterProvider transporterProvider = mock(TransporterProvider.class);
        when(transporterProvider.newTransporter(same(resolverSession), any())).thenReturn(mock(Transporter.class));
        try (var transport = new DefaultTransportProvider(transporterProvider).transport(session, repository)) {
            ArgumentCaptor<RemoteRepository> captor = ArgumentCaptor.forClass(RemoteRepository.class);
            verify(transporterProvider).newTransporter(same(resolverSession), captor.capture());
            return captor.getValue();
        }
    }
}
