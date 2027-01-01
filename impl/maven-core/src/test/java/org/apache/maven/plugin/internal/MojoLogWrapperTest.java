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
package org.apache.maven.plugin.internal;

import org.apache.maven.api.logging.Logger;
import org.apache.maven.plugin.logging.Log;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MojoLogWrapperTest {
    @Test
    void forwardsLegacyMessagesAndThrowables() {
        Logger logger = mock(Logger.class);
        when(logger.isWarnEnabled()).thenReturn(true);
        Log log = new MojoLogWrapper(logger);
        var failure = new IllegalStateException("failure");

        log.warn(new StringBuilder("legacy warning"), failure);
        log.error(failure);

        verify(logger).warn("legacy warning", failure);
        verify(logger).error("", failure);
    }

    @Test
    void skipsRenderingWhenDebugIsDisabled() {
        Logger logger = mock(Logger.class);
        CharSequence content = mock(CharSequence.class);
        Log log = new MojoLogWrapper(logger);

        log.debug(content);

        verify(logger).isDebugEnabled();
        verifyNoInteractions(content);
    }
}
