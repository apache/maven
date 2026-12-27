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
package org.apache.maven.api.spi;

import java.util.Objects;

import org.apache.maven.api.annotations.Experimental;
import org.apache.maven.api.annotations.Immutable;
import org.apache.maven.api.annotations.Nonnull;

/**
 * Describes a dependency collection, flattening, or resolution requirement contributed
 * dynamically at build-plan construction time by a {@link BuildPlanContributor}.
 *
 * @since 4.2.0
 */
@Experimental
@Immutable
public interface DependencyRequirement {

    /**
     * {@return the request type, one of {@code collect}, {@code flatten}, or {@code resolve}}
     */
    @Nonnull
    String requestType();

    /**
     * {@return the {@code PathScope} id (e.g. {@code "test-runtime"}), or empty string for
     * collection-only requests ({@code requestType = "collect"})}
     */
    @Nonnull
    String pathScope();

    /**
     * Creates a collection-only dependency requirement ({@code requestType = "collect"}).
     *
     * @return a collection-only {@link DependencyRequirement}
     */
    @Nonnull
    static DependencyRequirement collect() {
        return new DependencyRequirementImpl("collect", "");
    }

    /**
     * Creates a flattening dependency requirement ({@code requestType = "flatten"}) for the given path scope.
     *
     * @param pathScope the path scope id (must not be {@code null})
     * @return a flattening {@link DependencyRequirement}
     */
    @Nonnull
    static DependencyRequirement flatten(@Nonnull String pathScope) {
        return new DependencyRequirementImpl("flatten", Objects.requireNonNull(pathScope, "pathScope"));
    }

    /**
     * Creates a resolution dependency requirement ({@code requestType = "resolve"}) for the given path scope.
     *
     * @param pathScope the path scope id (must not be {@code null})
     * @return a resolution {@link DependencyRequirement}
     */
    @Nonnull
    static DependencyRequirement resolve(@Nonnull String pathScope) {
        return new DependencyRequirementImpl("resolve", Objects.requireNonNull(pathScope, "pathScope"));
    }
}
