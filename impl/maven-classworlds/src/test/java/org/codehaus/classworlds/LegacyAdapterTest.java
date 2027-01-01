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
package org.codehaus.classworlds;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Tests the adapters between the legacy and the current classworlds API.
 */
@SuppressWarnings("deprecation")
class LegacyAdapterTest {

    @Test
    void adapterHasNoParentIfRealmHasNone() throws Exception {
        org.codehaus.plexus.classworlds.ClassWorld world = new org.codehaus.plexus.classworlds.ClassWorld();
        org.codehaus.plexus.classworlds.realm.ClassRealm parent = world.newRealm("parent");
        ClassRealmAdapter adapter = ClassRealmAdapter.getInstance(world.newRealm("child"));

        assertNull(adapter.getParent());
        assertNull(adapter.getParentRealm());

        adapter.setParent(ClassRealmAdapter.getInstance(parent));

        assertEquals("parent", adapter.getParent().getId());
        assertEquals("parent", adapter.getParentRealm().getId());
    }

    @Test
    void reverseAdapterHasNoParentOrSourceIfRealmHasNone() throws Exception {
        ClassWorld world = new ClassWorld();
        ClassRealm parent = world.newRealm("parent");
        ClassRealmReverseAdapter adapter = ClassRealmReverseAdapter.getInstance(
                ClassRealmAdapter.getInstance(new org.codehaus.plexus.classworlds.ClassWorld().newRealm("child")));

        assertNull(adapter.getParentRealm());
        assertNull(adapter.locateSourceRealm("org.example.Missing"));

        adapter.setParentRealm(null);
        assertNull(adapter.getParentRealm());

        adapter.setParentRealm(ClassRealmReverseAdapter.getInstance(parent));
        assertEquals("parent", adapter.getParentRealm().getId());
    }

    @Test
    void equalAdaptersHaveEqualHashCodes() throws Exception {
        org.codehaus.plexus.classworlds.realm.ClassRealm realm =
                new org.codehaus.plexus.classworlds.ClassWorld().newRealm("realm");
        ClassRealmAdapter first = ClassRealmAdapter.getInstance(realm);
        ClassRealmAdapter second = ClassRealmAdapter.getInstance(realm);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());

        Set<ClassRealm> realms = new HashSet<>();
        realms.add(first);
        realms.add(second);
        assertEquals(1, realms.size());
    }

    @Test
    void worldAdapterIsReusedWhileInUse() {
        ClassWorld world = new ClassWorld();
        ClassWorldReverseAdapter adapter = ClassWorldReverseAdapter.getInstance(world);

        System.gc();

        assertNotNull(adapter);
        assertSame(adapter, ClassWorldReverseAdapter.getInstance(world));
    }

    @Test
    void worldAdapterDoesNotKeepWorldReachable() throws Exception {
        WeakReference<ClassWorld> world = adaptedWorld();

        for (int i = 0; i < 50 && world.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }

        assertNull(world.get());
    }

    private static WeakReference<ClassWorld> adaptedWorld() {
        ClassWorld world = new ClassWorld();
        ClassWorldReverseAdapter.getInstance(world);
        return new WeakReference<>(world);
    }
}
