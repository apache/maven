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

import java.util.List;

import org.apache.maven.api.plugin.descriptor.AfterLink;
import org.apache.maven.plugin.descriptor.MojoDescriptor;

public final class MojoAggregation {
    private MojoAggregation() {}

    /**
     * Checks whether a Mojo declares aggregation through the legacy flag or a Maven 4
     * {@code @After(type = CHILDREN)} constraint.
     */
    public static boolean aggregatesChildren(MojoDescriptor descriptor) {
        if (descriptor.isAggregator()) {
            return true;
        }
        if (!descriptor.isV4Api()) {
            return false;
        }
        List<AfterLink> afterLinks = descriptor.getMojoDescriptorV4().getAfterLinks();
        return afterLinks != null && afterLinks.stream().anyMatch(link -> "CHILDREN".equals(link.getType()));
    }
}
