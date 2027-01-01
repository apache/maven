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
package org.apache.maven.internal.impl;

import java.util.Set;
import java.util.stream.Collectors;

import org.apache.maven.api.Service;
import org.apache.maven.di.Injector;
import org.apache.maven.di.Key;
import org.apache.maven.di.impl.Binding;
import org.apache.maven.di.impl.InjectorImpl;
import org.codehaus.plexus.DefaultContainerConfiguration;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusConstants;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ServiceBindingsTest {

    /**
     * Components bound to {@link Service} with the same name replace each other silently, see
     * <a href="https://github.com/apache/maven/issues/14463">GH-14463</a>.
     */
    @Test
    void allSisuServicesAreBoundToService() throws Exception {
        DefaultPlexusContainer container = new DefaultPlexusContainer(new DefaultContainerConfiguration()
                .setClassPathScanning(PlexusConstants.SCANNING_INDEX)
                .setAutoWiring(true));
        try {
            InjectorImpl injector = (InjectorImpl) container.lookup(Injector.class);

            Set<Class<?>> services = injector.getAllBindings(Service.class).stream()
                    .map(Binding::getOriginalKey)
                    .map(Key::getRawType)
                    .collect(Collectors.toSet());

            Set<Class<?>> expected =
                    Set.of(DefaultArtifactManager.class, DefaultProjectManager.class, DefaultLifecycleExecutor.class);
            assertTrue(services.containsAll(expected), () -> "Expected " + expected + " in " + services);
        } finally {
            container.dispose();
        }
    }
}
