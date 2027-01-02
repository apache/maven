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
package org.apache.maven.api.logging;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BufferingArgumentTest {

    @AfterEach
    void resetLoggerManager() {
        LoggerManager.set(null);
    }

    @Test
    void bootstrapArgumentsRespectLevelAndKeepTheirOrder() {
        BufferingLoggerManager manager = new BufferingLoggerManager();
        LoggerManager.set(manager);
        Logger logger = manager.getLogger("test.logger");
        AtomicInteger calls = new AtomicInteger();

        logger.atDebug()
                .addArgument("unseen")
                .addArgument(calls::incrementAndGet)
                .log("{0} {1}");
        logger.atWarn().addArgument("first").addArgument(calls::incrementAndGet).log("{0} {1} {2}", "last");

        List<LogEvent> events = new ArrayList<>();
        manager.drainTo(events::add);
        assertEquals(1, calls.get());
        assertEquals(1, events.size());
        assertEquals("first 1 last", events.get(0).message());
    }

    @Test
    void bootstrapTerminalSuppliersRespectLevelAndKeepTheirOrder() {
        BufferingLoggerManager manager = new BufferingLoggerManager();
        LoggerManager.set(manager);
        Logger logger = manager.getLogger("test.logger");
        AtomicInteger calls = new AtomicInteger();
        Supplier<Object> unexpected = () -> {
            throw new AssertionError("Disabled logging evaluated an argument");
        };

        logger.atDebug().log("{0}", unexpected);
        logger.atDebug().log("{0} {1}", unexpected, unexpected);
        logger.atWarn().addArgument("first").log("{0} {1}", calls::incrementAndGet);
        logger.atWarn().log("{0} {1}", calls::incrementAndGet, calls::incrementAndGet);

        List<LogEvent> events = new ArrayList<>();
        manager.drainTo(events::add);
        assertEquals(3, calls.get());
        assertEquals(
                List.of("first 1", "2 3"),
                events.stream().map(LogEvent::message).toList());
    }
}
