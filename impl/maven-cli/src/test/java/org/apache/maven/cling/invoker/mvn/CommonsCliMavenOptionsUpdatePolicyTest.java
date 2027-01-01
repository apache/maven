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
package org.apache.maven.cling.invoker.mvn;

import org.apache.commons.cli.ParseException;
import org.apache.maven.api.cli.mvn.MavenOptions;
import org.eclipse.aether.repository.RepositoryPolicy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for {@code --update-all} / {@code -U} / {@code --update-snapshots} update policy mapping.
 * See <a href="https://github.com/apache/maven/issues/13851">gh-13851</a>.
 */
class CommonsCliMavenOptionsUpdatePolicyTest {

    private MavenOptions parse(String... args) throws ParseException {
        return CommonsCliMavenOptions.parse("test", args);
    }

    // ------------------------------------------------------------------ --update-all / -U

    @Test
    void updateAllSetsBothArtifactAndMetadataUpdatePoliciesToAlways() throws ParseException {
        MavenOptions options = parse("--update-all");
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.artifactsUpdatePolicy().orElse(null));
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.metadataUpdatePolicy().orElse(null));
    }

    @Test
    void shortUdSetsBothArtifactAndMetadataUpdatePoliciesToAlways() throws ParseException {
        MavenOptions options = parse("-U");
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.artifactsUpdatePolicy().orElse(null));
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.metadataUpdatePolicy().orElse(null));
    }

    @Test
    void updateAllDoesNotSetArtifactUpdatePolicyWhenDefaultAbsent() throws ParseException {
        MavenOptions options = parse("validate");
        assertFalse(options.artifactsUpdatePolicy().isPresent());
        assertFalse(options.metadataUpdatePolicy().isPresent());
    }

    // ------------------------------------------------------------------ --update-snapshots deprecated alias

    @Test
    void updateSnapshotsRemainsFunctionalAsDeprecatedAlias() throws ParseException {
        MavenOptions options = parse("--update-snapshots");
        assertTrue(options.updateSnapshots().orElse(false));
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.artifactsUpdatePolicy().orElse(null));
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.metadataUpdatePolicy().orElse(null));
    }

    // ------------------------------------------------------------------ -UA / -UM equivalence (precedence preserved)

    @Test
    void uaUmEqualsUpdateAll() throws ParseException {
        MavenOptions updateAll = parse("--update-all");
        MavenOptions uaUm = parse("--update-artifacts", "--update-metadata");
        assertEquals(updateAll.artifactsUpdatePolicy(), uaUm.artifactsUpdatePolicy());
        assertEquals(updateAll.metadataUpdatePolicy(), uaUm.metadataUpdatePolicy());
    }

    @Test
    void explicitUpdatePolicyOverridesUA() throws ParseException {
        MavenOptions options = parse("--update-artifacts", "--artifacts-update-policy", "daily");
        assertEquals("daily", options.artifactsUpdatePolicy().orElse(null));
    }

    @Test
    void explicitMetadataUpdatePolicyOverridesUM() throws ParseException {
        MavenOptions options = parse("--update-metadata", "--metadata-update-policy", "never");
        assertEquals("never", options.metadataUpdatePolicy().orElse(null));
    }

    @Test
    void updateAllPlusExplicitArtifactPolicyKeepsMetadataAlways() throws ParseException {
        MavenOptions options = parse("--update-all", "--artifacts-update-policy", "daily");
        assertEquals("daily", options.artifactsUpdatePolicy().orElse(null));
        assertEquals(
                RepositoryPolicy.UPDATE_POLICY_ALWAYS,
                options.metadataUpdatePolicy().orElse(null));
    }
}
