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
package org.apache.maven.profiles;

import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.apache.maven.model.Profile;
import org.apache.maven.profiles.activation.ProfileActivationException;

/**
 * ProfileManager
 *
 * @deprecated Part of maven-compat, which is planned for removal in a future Maven 4 release
 *             (<a href="https://github.com/apache/maven/issues/8177">apache/maven#8177</a>).
 */
@Deprecated(forRemoval = true)
public interface ProfileManager {

    @Deprecated(forRemoval = true)
    void addProfile(Profile profile);

    @Deprecated(forRemoval = true)
    void explicitlyActivate(String profileId);

    @Deprecated(forRemoval = true)
    void explicitlyActivate(List<String> profileIds);

    @Deprecated(forRemoval = true)
    void explicitlyDeactivate(String profileId);

    @Deprecated(forRemoval = true)
    void explicitlyDeactivate(List<String> profileIds);

    @Deprecated(forRemoval = true)
    List getActiveProfiles() throws ProfileActivationException;

    @Deprecated(forRemoval = true)
    void addProfiles(List<Profile> profiles);

    @Deprecated(forRemoval = true)
    Map getProfilesById();

    @Deprecated(forRemoval = true)
    List<String> getExplicitlyActivatedIds();

    @Deprecated(forRemoval = true)
    List<String> getExplicitlyDeactivatedIds();

    @Deprecated(forRemoval = true)
    List getIdsActivatedByDefault();

    @Deprecated(forRemoval = true)
    Properties getRequestProperties();
}
