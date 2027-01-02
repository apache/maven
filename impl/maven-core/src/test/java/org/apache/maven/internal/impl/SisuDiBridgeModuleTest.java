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

import org.apache.maven.di.Injector;
import org.codehaus.plexus.DefaultContainerConfiguration;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusConstants;
import org.codehaus.plexus.classworlds.ClassWorld;
import org.codehaus.plexus.classworlds.realm.ClassRealm;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class SisuDiBridgeModuleTest {

    @Test
    void injectorOfPluginRealmIsOnlyVisibleFromThatRealm() throws Exception {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try (ClassWorld classWorld = new ClassWorld("plexus.core", previous)) {
            ClassRealm coreRealm = classWorld.getClassRealm("plexus.core");
            ClassRealm pluginRealm = classWorld.newRealm("plugin", null);
            pluginRealm.importFrom(coreRealm, Injector.class.getPackageName());

            Thread.currentThread().setContextClassLoader(coreRealm);
            DefaultPlexusContainer container = new DefaultPlexusContainer(new DefaultContainerConfiguration()
                    .setClassWorld(classWorld)
                    .setRealm(coreRealm)
                    .setClassPathScanning(PlexusConstants.SCANNING_INDEX)
                    .setAutoWiring(true));
            try {
                container.setLookupRealm(null);
                Injector coreInjector = container.lookup(Injector.class);

                // DefaultMavenPluginManager.discoverPluginComponents() installs the module for each plugin realm
                Thread.currentThread().setContextClassLoader(pluginRealm);
                container.discoverComponents(pluginRealm, new SisuDiBridgeModule(true));
                assertNotSame(coreInjector, container.lookup(Injector.class));

                Thread.currentThread().setContextClassLoader(coreRealm);
                assertSame(coreInjector, container.lookup(Injector.class));
            } finally {
                container.dispose();
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }
}
