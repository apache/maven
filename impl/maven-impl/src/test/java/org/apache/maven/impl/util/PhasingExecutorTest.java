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
package org.apache.maven.impl.util;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PhasingExecutorTest {

    @Test
    void testPhaser() {
        try (PhasingExecutor p = new PhasingExecutor(Executors.newFixedThreadPool(4))) {
            p.execute(() -> waitSomeTime(p, 2));
        }
    }

    /**
     * Verifies that {@code phase()} waits for ALL tasks to complete, including tasks
     * spawned by other tasks during the phase. Previously the phase could exit when
     * the number of completed tasks exceeded the number of still-active tasks, which
     * allowed premature exit when tasks kept spawning new work.
     */
    @Test
    void phaseWaitsForRecursivelySpawnedTasks() {
        AtomicInteger completed = new AtomicInteger();
        int depth = 5;

        try (PhasingExecutor p = new PhasingExecutor(Executors.newFixedThreadPool(4))) {
            try (AutoCloseable phase = p.phase()) {
                p.execute(() -> spawnChain(p, completed, depth));
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
            // After phase close, ALL tasks (including recursively spawned ones) must be done
            assertEquals(depth, completed.get(), "phase() must wait for all recursively spawned tasks");
        }
    }

    private void spawnChain(Executor executor, AtomicInteger completed, int remaining) {
        try {
            Thread.sleep(10);
            completed.incrementAndGet();
            if (remaining > 1) {
                executor.execute(() -> spawnChain(executor, completed, remaining - 1));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    private void waitSomeTime(Executor executor, int nb) {
        try {
            Thread.sleep(10);
            if (nb > 0) {
                executor.execute(() -> waitSomeTime(executor, nb - 1));
            }
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }
}
