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

import org.apache.maven.api.services.Request;
import org.eclipse.aether.RequestTrace;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RequestTraceHelperTest {

    @Test
    void testEnterWithRequestData() {
        InternalSession session = mock(InternalSession.class);
        Request<?> request = mock(Request.class);
        org.apache.maven.api.services.RequestTrace existingTrace =
                new org.apache.maven.api.services.RequestTrace(null, "test");

        when(request.getTrace()).thenReturn(existingTrace);

        RequestTraceHelper.ResolverTrace result = RequestTraceHelper.enter(session, request);

        assertNotNull(result);
        assertEquals(existingTrace, result.mvnTrace());
        verify(session).setCurrentTrace(existingTrace);
    }

    @Test
    void testInterpretTraceWithArtifactRequest() {
        ArtifactRequest artifactRequest = mock(ArtifactRequest.class);
        RequestTrace trace = RequestTrace.newChild(null, artifactRequest);

        String result = RequestTraceHelper.interpretTrace(false, trace);

        assertTrue(
                result.startsWith("artifact request for "),
                "Expected " + result + " to start with " + "artifact request for ");
    }

    @Test
    void testToMavenWithNullTrace() {
        assertNull(RequestTraceHelper.toMaven("test", null));
    }

    @Test
    void testToResolverWithNullTrace() {
        assertNull(RequestTraceHelper.toResolver(null));
    }

    @Test
    void testExitResetsParentTrace() {
        InternalSession session = mock(InternalSession.class);
        org.apache.maven.api.services.RequestTrace previousTrace =
                new org.apache.maven.api.services.RequestTrace(null, "previous");
        org.apache.maven.api.services.RequestTrace currentTrace =
                new org.apache.maven.api.services.RequestTrace(null, "current");

        RequestTraceHelper.ResolverTrace resolverTrace =
                new RequestTraceHelper.ResolverTrace(session, "test", null, currentTrace, previousTrace);

        RequestTraceHelper.exit(resolverTrace);

        verify(session).setCurrentTrace(previousTrace);
    }

    @Test
    void testExplicitRequestTraceRestoresPreviousSessionTrace() {
        InternalSession session = mock(InternalSession.class);
        Request<?> request = mock(Request.class);
        org.apache.maven.api.services.RequestTrace previousTrace =
                new org.apache.maven.api.services.RequestTrace("context");
        org.apache.maven.api.services.RequestTrace explicitParent =
                new org.apache.maven.api.services.RequestTrace("explicit-parent");
        org.apache.maven.api.services.RequestTrace explicitTrace =
                new org.apache.maven.api.services.RequestTrace(explicitParent, "explicit");
        when(session.getCurrentTrace()).thenReturn(previousTrace);
        when(request.getTrace()).thenReturn(explicitTrace);

        RequestTraceHelper.ResolverTrace resolverTrace = RequestTraceHelper.enter(session, request);
        RequestTraceHelper.exit(resolverTrace);

        verify(session).setCurrentTrace(explicitTrace);
        verify(session).setCurrentTrace(previousTrace);
        verify(session, times(2)).setCurrentTrace(ArgumentMatchers.any());
    }
}
