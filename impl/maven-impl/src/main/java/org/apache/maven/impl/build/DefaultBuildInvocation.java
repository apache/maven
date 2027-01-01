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
package org.apache.maven.impl.build;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.apache.maven.api.BuildInvocation;
import org.apache.maven.api.MakeBehavior;
import org.apache.maven.api.ReactorFailureBehavior;
import org.apache.maven.api.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Internal immutable implementation of {@link org.apache.maven.api.BuildInvocation}.
 *
 * @param goals                   the goals to execute
 * @param userProperties          user-defined properties (sensitive values masked)
 * @param systemInfo              system information captured at invocation time
 * @param activeProfiles          profiles explicitly activated by the user
 * @param selectedProjects        projects selected via {@code -pl}
 * @param excludedProjects        projects excluded via {@code -pl !...}
 * @param makeBehavior            reactor make behaviour ({@code -am}, {@code -amd})
 * @param resumeFrom              project to resume from ({@code -rf})
 * @param reactorFailureBehavior  how the reactor should behave on failures ({@code -fae}, {@code -ff}, {@code -fn})
 * @param offline                 whether Maven is running in offline mode
 * @param updateSnapshots         whether to force snapshot updates
 * @param batchMode               whether Maven is running in batch (non-interactive) mode
 * @param recursive               whether the build recurses into sub-projects
 * @param resume                  whether to resume a previously interrupted build
 * @param threads                 degree of concurrency ({@code -T})
 */
public record DefaultBuildInvocation(
        List<String> goals,
        Map<String, String> userProperties,
        Map<String, String> systemInfo,
        List<String> activeProfiles,
        List<String> selectedProjects,
        List<String> excludedProjects,
        MakeBehavior makeBehavior,
        String resumeFrom,
        ReactorFailureBehavior reactorFailureBehavior,
        boolean offline,
        boolean updateSnapshots,
        boolean batchMode,
        boolean recursive,
        boolean resume,
        int threads)
        implements BuildInvocation {

    private static final Logger LOGGER = LoggerFactory.getLogger(DefaultBuildInvocation.class);

    private static final Set<String> SENSITIVE_KEY_FRAGMENTS =
            Set.of("password", "passwd", "secret", "token", "apikey", "api_key", "credential", "passphrase");

    public DefaultBuildInvocation {
        goals = List.copyOf(goals);
        userProperties = Map.copyOf(userProperties);
        systemInfo = Map.copyOf(systemInfo);
        activeProfiles = List.copyOf(activeProfiles);
        selectedProjects = List.copyOf(selectedProjects);
        excludedProjects = List.copyOf(excludedProjects);
    }

    /**
     * Creates a minimal {@link BuildInvocation} with user properties, system info, and
     * concurrency settings from the given session.
     * <p>
     * Note: {@code goals}, {@code activeProfiles}, {@code selectedProjects},
     * {@code excludedProjects}, {@code makeBehavior}, and {@code resumeFrom} are
     * not extracted by this method; only {@code userProperties}, {@code systemInfo},
     * and {@code threads} are populated from the session.
     *
     * @param session the Maven session (new API)
     * @return a new immutable build invocation instance
     */
    public static BuildInvocation from(Session session) {
        // Build a minimal invocation from session properties
        Map<String, String> userProps = new LinkedHashMap<>();
        session.getUserProperties().forEach((k, v) -> {
            String value = isSensitiveKey(k) ? "***" : v;
            userProps.put(k, value);
        });

        Map<String, String> sysInfo = new TreeMap<>();
        addSystemProp(sysInfo, "os.name");
        addSystemProp(sysInfo, "os.arch");
        addSystemProp(sysInfo, "os.version");
        addSystemProp(sysInfo, "java.vendor");
        addSystemProp(sysInfo, "java.vm.name");
        addSystemProp(sysInfo, "java.vm.version");
        addSystemProp(sysInfo, "maven.home");
        // Note: user.home and user.name are captured for diagnostics (e.g. identifying
        // CI vs developer builds). The report is written to target/build-reports/ which
        // is local and gitignored. Do not include these properties in reports that may
        // be shared externally.
        addSystemProp(sysInfo, "user.home");
        addSystemProp(sysInfo, "user.name");
        sysInfo.put("available.processors", String.valueOf(Runtime.getRuntime().availableProcessors()));

        return new DefaultBuildInvocation(
                List.of(),
                Map.copyOf(userProps),
                Map.copyOf(sysInfo),
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                ReactorFailureBehavior.FAIL_FAST,
                false,
                false,
                false,
                true,
                false,
                session.getDegreeOfConcurrency());
    }

    public static boolean isSensitiveKey(String key) {
        String lower = key.toLowerCase(Locale.ROOT);
        for (String fragment : SENSITIVE_KEY_FRAGMENTS) {
            if (lower.contains(fragment)) {
                return true;
            }
        }
        return false;
    }

    private static void addSystemProp(Map<String, String> map, String key) {
        String value = System.getProperty(key);
        if (value != null) {
            map.put(key, value);
        }
    }
}
