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

import org.apache.maven.api.logging.Logger;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DebugConfigurationListenerTest {

    @Test
    void nativeLoggerFormatsArraysAndNulls() {
        Logger logger = mock(Logger.class);
        when(logger.isDebugEnabled()).thenReturn(true);
        var listener = DebugConfigurationListener.forMavenLogger(logger);

        listener.notifyFieldChangeUsingSetter("items", new int[] {1, 2}, null);
        listener.notifyFieldChangeUsingReflection("optional", null, null);

        verify(logger).debug("  ({0}) {1} = {2}", "s", "items", "[1, 2]");
        verify(logger).debug("  ({0}) {1} = {2}", "f", "optional", "null");
    }

    @Test
    void slf4jLoggerRetainsItsMessageTemplates() {
        org.slf4j.Logger logger = mock(org.slf4j.Logger.class);
        when(logger.isDebugEnabled()).thenReturn(true);
        var listener = new DebugConfigurationListener(logger);

        listener.notifyFieldChangeUsingSetter("items", new int[] {1, 2}, null);
        listener.notifyFieldChangeUsingReflection("optional", null, null);

        verify(logger).debug("  (s) {} = {}", "items", "[1, 2]");
        verify(logger).debug("  (f) {} = {}", "optional", "null");
    }

    @Test
    void skipsRenderingWhenDebugIsDisabled() {
        Object value = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("Debug logging rendered a value while disabled");
            }
        };
        var nativeListener = DebugConfigurationListener.forMavenLogger(mock(Logger.class));
        var slf4jListener = new DebugConfigurationListener(mock(org.slf4j.Logger.class));

        nativeListener.notifyFieldChangeUsingSetter("value", value, null);
        slf4jListener.notifyFieldChangeUsingReflection("value", value, null);
    }
}
