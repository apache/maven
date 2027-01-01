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
package org.codehaus.plexus.classworlds.realm;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.codehaus.plexus.classworlds.ClassWorld;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A plugin realm is shared between the modules of a parallel build, so imports may be added while other threads load
 * classes through the same realm.
 */
class ClassRealmConcurrentImportTest {

    private static final int WRITERS = 4;

    private static final int READERS = 4;

    private static final int IMPORTS_PER_WRITER = 1_000;

    @Test
    void concurrentImportsAndLoadsKeepEveryImport() throws Exception {
        try (ClassWorld world = new ClassWorld()) {
            runConcurrently(world);
        }
    }

    private static void runConcurrently(ClassWorld world) throws Exception {
        ClassRealm realm = world.newRealm("shared", null);
        ClassRealm foreign = world.newRealm("foreign", null);

        ExecutorService executor = Executors.newFixedThreadPool(WRITERS + READERS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            AtomicBoolean writing = new AtomicBoolean(true);
            List<Future<?>> writers = new ArrayList<>();
            List<Future<?>> readers = new ArrayList<>();

            for (int w = 0; w < WRITERS; w++) {
                int writer = w;
                writers.add(executor.submit((Callable<Void>) () -> {
                    start.await();
                    for (int i = 0; i < IMPORTS_PER_WRITER; i++) {
                        realm.importFrom(foreign, "w" + writer + ".p" + i);
                        realm.importFromParent("w" + writer + ".p" + i);
                    }
                    return null;
                }));
            }

            for (int r = 0; r < READERS; r++) {
                int reader = r;
                readers.add(executor.submit((Callable<Void>) () -> {
                    start.await();
                    while (writing.get()) {
                        realm.getImportClassLoader("w" + reader + ".p1.Missing");
                        realm.isImportedFromParent("w" + reader + ".p1.Missing");
                        realm.getImportRealms();
                        try {
                            realm.loadClass("absent.Missing");
                        } catch (ClassNotFoundException expected) {
                            // nothing provides it; only the walk over the imports matters
                        }
                    }
                    return null;
                }));
            }

            start.countDown();
            try {
                for (Future<?> f : writers) {
                    f.get(60, TimeUnit.SECONDS);
                }
            } finally {
                writing.set(false);
            }
            for (Future<?> f : readers) {
                f.get(60, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        for (int w = 0; w < WRITERS; w++) {
            for (int i = 0; i < IMPORTS_PER_WRITER; i++) {
                String className = "w" + w + ".p" + i + ".Type";
                assertSame(foreign, realm.getImportClassLoader(className), "import lost for " + className);
                assertTrue(realm.isImportedFromParent(className), "parent import lost for " + className);
            }
        }
    }
}
