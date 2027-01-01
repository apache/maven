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
package org.apache.maven.artifact.repository.metadata;

import java.util.Iterator;
import java.util.List;

import org.apache.maven.artifact.repository.ArtifactRepository;

/**
 * Metadata for the group directory of the repository.
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public class GroupRepositoryMetadata extends AbstractRepositoryMetadata {
    private final String groupId;

    public GroupRepositoryMetadata(String groupId) {
        super(new Metadata());
        this.groupId = groupId;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean storedInGroupDirectory() {
        return true;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean storedInArtifactVersionDirectory() {
        return false;
    }

    @Override
    @Deprecated(forRemoval = true)
    public String getGroupId() {
        return groupId;
    }

    @Override
    @Deprecated(forRemoval = true)
    public String getArtifactId() {
        return null;
    }

    @Override
    @Deprecated(forRemoval = true)
    public String getBaseVersion() {
        return null;
    }

    @Deprecated(forRemoval = true)
    public void addPluginMapping(String goalPrefix, String artifactId) {
        addPluginMapping(goalPrefix, artifactId, artifactId);
    }

    @Deprecated(forRemoval = true)
    public void addPluginMapping(String goalPrefix, String artifactId, String name) {
        List<Plugin> plugins = getMetadata().getPlugins();
        boolean found = false;
        for (Iterator<Plugin> i = plugins.iterator(); i.hasNext() && !found; ) {
            Plugin plugin = i.next();
            if (plugin.getPrefix().equals(goalPrefix)) {
                found = true;
            }
        }
        if (!found) {
            Plugin plugin = new Plugin();
            plugin.setPrefix(goalPrefix);
            plugin.setArtifactId(artifactId);
            plugin.setName(name);

            getMetadata().addPlugin(plugin);
        }
    }

    @Override
    @Deprecated(forRemoval = true)
    public Object getKey() {
        return groupId;
    }

    @Override
    @Deprecated(forRemoval = true)
    public boolean isSnapshot() {
        return false;
    }

    @Override
    @Deprecated(forRemoval = true)
    public ArtifactRepository getRepository() {
        return null;
    }

    @Override
    @Deprecated(forRemoval = true)
    public void setRepository(ArtifactRepository remoteRepository) {
        // intentionally blank
    }
}
