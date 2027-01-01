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
package org.apache.maven.plugin;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import org.apache.maven.model.Plugin;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.eclipse.aether.RepositorySystemSession;
import org.eclipse.aether.graph.DependencyFilter;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.RemoteRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DefaultPluginRealmCacheArtifactIdentityTest {

    @TempDir
    Path tempDir;

    @Test
    void artifactIdentityPartitionsCacheKeys() {
        DefaultPluginRealmCache cache = new DefaultPluginRealmCache();
        Plugin plugin = plugin();
        RepositorySystemSession session = session();

        PluginRealmCache.Key first = cache.createKey(plugin, null, Map.of(), null, List.of(), session, "one");
        PluginRealmCache.Key same = cache.createKey(plugin, null, Map.of(), null, List.of(), session, "one");
        PluginRealmCache.Key second = cache.createKey(plugin, null, Map.of(), null, List.of(), session, "two");
        PluginRealmCache.Key ordinary = cache.createKey(plugin, null, Map.of(), null, List.of(), session);

        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertNotEquals(first, second);
        assertNotEquals(first, ordinary);

        ClassRealm realm = mock(ClassRealm.class);
        when(realm.getId()).thenReturn("realm-one");
        cache.put(first, realm, List.of());

        assertSame(realm, cache.get(same).getRealm());
        assertNull(cache.get(second));
        assertNull(cache.get(ordinary));
    }

    @Test
    void defaultCreateKeyOverloadPreservesCustomCacheCompatibility() {
        PluginRealmCache.Key key = mock(PluginRealmCache.Key.class);
        List<String> calls = new ArrayList<>();
        PluginRealmCache custom = new PluginRealmCache() {
            @Override
            public Key createKey(
                    Plugin plugin,
                    ClassLoader parentRealm,
                    Map<String, ClassLoader> foreignImports,
                    DependencyFilter dependencyFilter,
                    List<RemoteRepository> repositories,
                    RepositorySystemSession session) {
                calls.add("six");
                return key;
            }

            @Override
            public CacheRecord get(Key ignored) {
                return null;
            }

            @Override
            public CacheRecord put(
                    Key ignored, ClassRealm pluginRealm, List<org.apache.maven.artifact.Artifact> artifacts) {
                return null;
            }

            @Override
            public void flush() {}

            @Override
            public void register(org.apache.maven.project.MavenProject project, Key ignored, CacheRecord record) {}
        };

        assertSame(key, custom.createKey(plugin(), null, Map.of(), null, List.of(), session(), "reactor-identity"));
        assertEquals(List.of("six"), calls);
    }

    @Test
    void concurrentConsumersShareSingleRealmCreation() throws Exception {
        DefaultPluginRealmCache cache = new DefaultPluginRealmCache();
        PluginRealmCache.Key key = cache.createKey(plugin(), null, Map.of(), null, List.of(), session(), "shared");
        ClassRealm realm = mock(ClassRealm.class);
        when(realm.getId()).thenReturn("shared-realm");
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Callable<PluginRealmCache.CacheRecord> task = () -> {
                start.await(5, TimeUnit.SECONDS);
                return cache.get(key, () -> {
                    loads.incrementAndGet();
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
                    return new PluginRealmCache.CacheRecord(realm, List.of());
                });
            };
            Future<PluginRealmCache.CacheRecord> first = executor.submit(task);
            Future<PluginRealmCache.CacheRecord> second = executor.submit(task);
            start.countDown();
            PluginRealmCache.CacheRecord firstRecord = first.get(10, TimeUnit.SECONDS);
            PluginRealmCache.CacheRecord secondRecord = second.get(10, TimeUnit.SECONDS);

            assertEquals(1, loads.get());
            assertSame(realm, firstRecord.getRealm());
            assertSame(realm, secondRecord.getRealm());
        } finally {
            executor.shutdownNow();
        }
    }

    private RepositorySystemSession session() {
        RepositorySystemSession session = mock(RepositorySystemSession.class);
        when(session.getLocalRepository()).thenReturn(new LocalRepository(tempDir.toString()));
        return session;
    }

    private static Plugin plugin() {
        Plugin plugin = new Plugin();
        plugin.setGroupId("phase6.audit");
        plugin.setArtifactId("phase6-maven-plugin");
        plugin.setVersion("1.0");
        return plugin;
    }
}
