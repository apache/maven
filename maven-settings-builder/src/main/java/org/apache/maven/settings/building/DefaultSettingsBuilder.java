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
package org.apache.maven.settings.building;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.maven.building.FileSource;
import org.apache.maven.building.Source;
import org.apache.maven.settings.Server;
import org.apache.maven.settings.Settings;
import org.apache.maven.settings.TrackableBase;
import org.apache.maven.settings.io.SettingsParseException;
import org.apache.maven.settings.io.SettingsReader;
import org.apache.maven.settings.io.SettingsWriter;
import org.apache.maven.settings.merge.MavenSettingsMerger;
import org.apache.maven.settings.validation.SettingsValidator;
import org.codehaus.plexus.interpolation.EnvarBasedValueSource;
import org.codehaus.plexus.interpolation.InterpolationException;
import org.codehaus.plexus.interpolation.InterpolationPostProcessor;
import org.codehaus.plexus.interpolation.PropertiesBasedValueSource;
import org.codehaus.plexus.interpolation.RegexBasedInterpolator;

/**
 * Builds the effective settings from a user settings file and/or a global settings file.
 *
 * @author Benjamin Bentmann
 */
@Named
@Singleton
public class DefaultSettingsBuilder implements SettingsBuilder {
    private static final String MAVEN_SETTINGS_STRICT = "maven.settings.strictParsing";

    private SettingsReader settingsReader;

    private SettingsWriter settingsWriter;

    private SettingsValidator settingsValidator;

    private final MavenSettingsMerger settingsMerger = new MavenSettingsMerger();

    @Inject
    public DefaultSettingsBuilder(
            SettingsReader settingsReader, SettingsWriter settingsWriter, SettingsValidator settingsValidator) {
        this.settingsReader = settingsReader;
        this.settingsWriter = settingsWriter;
        this.settingsValidator = settingsValidator;
    }

    public DefaultSettingsBuilder setSettingsReader(SettingsReader settingsReader) {
        this.settingsReader = settingsReader;
        return this;
    }

    public DefaultSettingsBuilder setSettingsWriter(SettingsWriter settingsWriter) {
        this.settingsWriter = settingsWriter;
        return this;
    }

    public DefaultSettingsBuilder setSettingsValidator(SettingsValidator settingsValidator) {
        this.settingsValidator = settingsValidator;
        return this;
    }

    @Override
    public SettingsBuildingResult build(SettingsBuildingRequest request) throws SettingsBuildingException {
        DefaultSettingsProblemCollector problems = new DefaultSettingsProblemCollector(null);

        boolean strict = Boolean.parseBoolean(request.getUserProperties()
                .getProperty(
                        MAVEN_SETTINGS_STRICT,
                        request.getSystemProperties().getProperty(MAVEN_SETTINGS_STRICT, Boolean.FALSE.toString())));

        Source globalSettingsSource =
                getSettingsSource(request.getGlobalSettingsFile(), request.getGlobalSettingsSource());
        Settings globalSettings = readSettingsFromString(
                globalSettingsSource,
                interpolateFromSourceToString(globalSettingsSource, request, problems),
                request,
                problems,
                strict);

        Source userSettingsSource = getSettingsSource(request.getUserSettingsFile(), request.getUserSettingsSource());
        Settings userSettings = readSettingsFromString(
                userSettingsSource,
                interpolateFromSourceToString(userSettingsSource, request, problems),
                request,
                problems,
                strict);

        settingsMerger.merge(userSettings, globalSettings, TrackableBase.GLOBAL_LEVEL);

        problems.setSource("");

        // for the special case of a drive-relative Windows path, make sure it's absolute to save plugins from trouble
        String localRepository = userSettings.getLocalRepository();
        if (localRepository != null && !localRepository.isEmpty()) {
            File file = new File(localRepository);
            if (!file.isAbsolute() && file.getPath().startsWith(File.separator)) {
                userSettings.setLocalRepository(file.getAbsolutePath());
            }
        }

        if (hasErrors(problems.getProblems())) {
            throw new SettingsBuildingException(problems.getProblems());
        }

        return new DefaultSettingsBuildingResult(userSettings, problems.getProblems());
    }

    private boolean hasErrors(List<SettingsProblem> problems) {
        if (problems != null) {
            for (SettingsProblem problem : problems) {
                if (SettingsProblem.Severity.ERROR.compareTo(problem.getSeverity()) >= 0) {
                    return true;
                }
            }
        }

        return false;
    }

    private Source getSettingsSource(File settingsFile, Source settingsSource) {
        if (settingsSource != null) {
            return settingsSource;
        } else if (settingsFile != null && settingsFile.exists()) {
            return new FileSource(settingsFile);
        }
        return null;
    }

    private Settings readSettingsFromString(
            Source settingsSource,
            String settingsString,
            SettingsBuildingRequest request,
            DefaultSettingsProblemCollector problems,
            boolean strict) {
        if (settingsSource == null) {
            return new Settings();
        }

        problems.setSource(settingsSource.getLocation());

        Settings settings;

        try {
            Map<String, ?> options = Collections.singletonMap(SettingsReader.IS_STRICT, Boolean.TRUE);

            try {
                settings = settingsReader.read(new StringReader(settingsString), options);
            } catch (SettingsParseException e) {
                if (strict) {
                    problems.add(
                            SettingsProblem.Severity.FATAL, e.getMessage(), e.getLineNumber(), e.getColumnNumber(), e);
                    return new Settings();
                } else {
                    options = Collections.singletonMap(SettingsReader.IS_STRICT, Boolean.FALSE);
                    settings = settingsReader.read(new StringReader(settingsString), options);
                    problems.add(
                            SettingsProblem.Severity.WARNING,
                            e.getMessage(),
                            e.getLineNumber(),
                            e.getColumnNumber(),
                            e);
                }
            }
        } catch (SettingsParseException e) {
            problems.add(
                    SettingsProblem.Severity.FATAL,
                    "Non-parseable settings " + settingsSource.getLocation() + ": " + e.getMessage(),
                    e.getLineNumber(),
                    e.getColumnNumber(),
                    e);
            return new Settings();
        } catch (IOException e) {
            problems.add(
                    SettingsProblem.Severity.FATAL,
                    "Non-readable settings " + settingsSource.getLocation() + ": " + e.getMessage(),
                    -1,
                    -1,
                    e);
            return new Settings();
        }

        settingsValidator.validate(settings, problems);
        settings.setServers(new ArrayList<>(serversByIds(settings.getServers())));

        return settings;
    }

    private String interpolateFromSourceToString(
            Source settingsSource, SettingsBuildingRequest request, SettingsProblemCollector problems) {
        String serializedSettings = null;
        if (settingsSource == null) {
            return "<settings></settings>";
        }
        try {
            try (InputStream inputStream = settingsSource.getInputStream()) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = inputStream.read(buffer)) != -1; ) {
                    bytes.write(buffer, 0, n);
                }
                serializedSettings = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
            }
            RegexBasedInterpolator interpolator = new RegexBasedInterpolator();
            interpolator.addValueSource(new PropertiesBasedValueSource(request.getUserProperties()));
            interpolator.addValueSource(new PropertiesBasedValueSource(request.getSystemProperties()));

            try {
                interpolator.addValueSource(new EnvarBasedValueSource());
            } catch (IOException e) {
                problems.add(
                        SettingsProblem.Severity.WARNING,
                        "Failed to use environment variables for interpolation: " + e.getMessage(),
                        -1,
                        -1,
                        e);
            }

            interpolator.addPostProcessor(new InterpolationPostProcessor() {
                @Override
                public Object execute(String expression, Object value) {
                    if (value != null) {
                        // we're going to parse this back in as XML so we need to escape XML markup
                        value = value.toString()
                                .replace("&", "&amp;")
                                .replace("<", "&lt;")
                                .replace(">", "&gt;");
                        return value;
                    }
                    return null;
                }
            });

            try {
                serializedSettings = interpolator.interpolate(serializedSettings, "settings");
            } catch (InterpolationException e) {
                problems.add(
                        SettingsProblem.Severity.ERROR, "Failed to interpolate settings: " + e.getMessage(), -1, -1, e);

                return serializedSettings;
            }

            return serializedSettings;
        } catch (IOException e) {
            problems.add(
                    SettingsProblem.Severity.ERROR, "Failed to interpolate settings: " + e.getMessage(), -1, -1, e);
            return serializedSettings;
        }
    }

    private List<Server> serversByIds(List<Server> servers) {
        return servers.stream()
                .flatMap(server -> Stream.concat(
                        Stream.of(server), server.getAliases().stream().map(id -> serverAlias(server, id))))
                .collect(Collectors.toList());
    }

    private Server serverAlias(Server server, String id) {
        Server alias = server.clone();
        alias.setId(id);
        alias.setAliases(Collections.emptyList());
        return alias;
    }
}
