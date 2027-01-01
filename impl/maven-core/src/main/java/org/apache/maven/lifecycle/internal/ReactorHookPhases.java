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
package org.apache.maven.lifecycle.internal;

import javax.inject.Named;
import javax.inject.Singleton;

/** Identifies the explicit phase bindings handled by reactor lifecycle hooks. */
@Named
@Singleton
public class ReactorHookPhases {
    private static final String BEFORE_REACTOR = "before:reactor";
    private static final String AFTER_REACTOR = "after:reactor";

    public boolean isReactorHookPhase(String phase) {
        return isBeforeReactor(phase) || AFTER_REACTOR.equals(phase);
    }

    boolean isBeforeReactor(String phase) {
        return BEFORE_REACTOR.equals(phase);
    }
}
