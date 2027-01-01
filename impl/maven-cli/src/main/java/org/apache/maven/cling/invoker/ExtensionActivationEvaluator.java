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
package org.apache.maven.cling.invoker;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.maven.api.Constants;
import org.apache.maven.api.settings.Activation;
import org.apache.maven.api.settings.ActivationFile;
import org.apache.maven.api.settings.ActivationOS;
import org.apache.maven.api.settings.ActivationProperty;
import org.apache.maven.api.settings.Extension;
import org.apache.maven.impl.model.profile.JdkVersionProfileActivator;
import org.apache.maven.utils.Os;
import org.eclipse.aether.util.version.GenericVersionScheme;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.VersionScheme;

/**
 * Lightweight evaluator for extension activation conditions in settings.xml.
 * Runs pre-DI, so it cannot use the injected profile activator services.
 * Reuses the same matching logic as profile activation where possible.
 * <p>
 * <b>File activation:</b> paths in {@code <exists>} and {@code <missing>} support
 * {@code ${...}} property interpolation using the user and system properties available
 * at extension load time.  Relative paths resolve against the JVM working directory,
 * not the Maven project directory. Unlike {@code FileProfileActivator}, which resolves
 * against {@code ${project.basedir}} via the model builder context, this evaluator has
 * no basedir available at extension loading time.  Use absolute paths or
 * {@code ${user.home}}-anchored paths in extension file activation conditions.
 * <p>
 * <b>Maven version range activation:</b> a property condition with {@code name=maven.version}
 * and a range value such as {@code [4.0.0,5.0.0)} is evaluated as a Maven version range
 * (matching {@code PropertyProfileActivator} semantics), not as a string comparison.
 */
public final class ExtensionActivationEvaluator {

    private static final VersionScheme VERSION_SCHEME = new GenericVersionScheme();

    private ExtensionActivationEvaluator() {}

    /**
     * Returns {@code true} if the extension should be loaded given the current environment.
     * An extension with no activation (or only {@code activeByDefault=true}) is always loaded.
     */
    public static boolean isActive(
            Extension extension, Map<String, String> userProperties, Map<String, String> systemProperties) {
        Activation activation = extension.activation();
        if (activation == null) {
            return true;
        }

        boolean hasConditions = false;

        if (activation.jdk() != null && !activation.jdk().isEmpty()) {
            hasConditions = true;
            String javaVersion = systemProperties.getOrDefault("java.version", "");
            if (javaVersion.isEmpty()) {
                return false;
            }
            try {
                if (!JdkVersionProfileActivator.isJavaVersionCompatible(activation.jdk(), javaVersion)) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false;
            }
        }

        if (activation.os() != null) {
            hasConditions = true;
            if (!isOsActive(activation.os(), systemProperties)) {
                return false;
            }
        }

        if (activation.property() != null) {
            hasConditions = true;
            if (!isPropertyActive(activation.property(), userProperties, systemProperties)) {
                return false;
            }
        }

        if (activation.file() != null) {
            hasConditions = true;
            if (!isFileActive(activation.file(), userProperties, systemProperties)) {
                return false;
            }
        }

        if (!hasConditions) {
            return activation.activeByDefault();
        }

        return true;
    }

    private static boolean isPropertyActive(
            ActivationProperty property, Map<String, String> userProperties, Map<String, String> systemProperties) {
        String name = property.name();
        if (name == null || name.isEmpty()) {
            return false;
        }

        boolean negate = false;
        if (name.startsWith("!")) {
            negate = true;
            name = name.substring(1);
        }

        String actual = userProperties.get(name);
        if (actual == null) {
            actual = systemProperties.get(name);
        }

        String expected = property.value();
        if (expected != null && !expected.isEmpty()) {
            boolean negateValue = false;
            if (expected.startsWith("!")) {
                negateValue = true;
                expected = expected.substring(1);
            }
            boolean result;
            if (Constants.MAVEN_VERSION.equals(name) && isMavenVersionRange(expected)) {
                result = isMavenVersionInRange(expected, actual);
            } else {
                result = expected.equals(actual);
            }
            return negateValue != result;
        }
        return negate != (actual != null && !actual.isEmpty());
    }

    /**
     * Returns {@code true} if the value looks like a Maven version range (starts with
     * {@code [} or {@code (}), matching the detection used by {@code PropertyProfileActivator}.
     */
    private static boolean isMavenVersionRange(String value) {
        return value.startsWith("[") || value.startsWith("(");
    }

    /**
     * Evaluates whether {@code actualVersion} is contained in the Maven version range
     * {@code range}.  Returns {@code false} on any parse error or if {@code actualVersion}
     * is null or empty.
     */
    private static boolean isMavenVersionInRange(String range, String actualVersion) {
        if (actualVersion == null || actualVersion.isEmpty()) {
            return false;
        }
        try {
            return VERSION_SCHEME.parseVersionRange(range).containsVersion(VERSION_SCHEME.parseVersion(actualVersion));
        } catch (InvalidVersionSpecificationException e) {
            return false;
        }
    }

    private static boolean isOsActive(ActivationOS os, Map<String, String> systemProperties) {
        if (os.family() == null && os.name() == null && os.arch() == null && os.version() == null) {
            return false;
        }

        String actualName = systemProperties.getOrDefault("os.name", Os.OS_NAME).toLowerCase(Locale.ENGLISH);
        String actualArch = systemProperties.getOrDefault("os.arch", Os.OS_ARCH).toLowerCase(Locale.ENGLISH);
        String actualVersion =
                systemProperties.getOrDefault("os.version", Os.OS_VERSION).toLowerCase(Locale.ENGLISH);

        if (os.family() != null) {
            String family = os.family().toLowerCase(Locale.ENGLISH);
            boolean negate = family.startsWith("!");
            if (negate) {
                family = family.substring(1);
            }
            if (negate == Os.isFamily(family, actualName)) {
                return false;
            }
        }
        if (os.name() != null) {
            String name = os.name().toLowerCase(Locale.ENGLISH);
            boolean negate = name.startsWith("!");
            if (negate) {
                name = name.substring(1);
            }
            if (negate == actualName.equals(name)) {
                return false;
            }
        }
        if (os.arch() != null) {
            String arch = os.arch().toLowerCase(Locale.ENGLISH);
            boolean negate = arch.startsWith("!");
            if (negate) {
                arch = arch.substring(1);
            }
            if (negate == actualArch.equals(arch)) {
                return false;
            }
        }
        if (os.version() != null) {
            String version = os.version().toLowerCase(Locale.ENGLISH);
            boolean negate = version.startsWith("!");
            if (negate) {
                version = version.substring(1);
            }
            boolean result;
            if (version.startsWith("regex:")) {
                result = Pattern.compile(os.version().substring(negate ? 7 : 6), Pattern.CASE_INSENSITIVE)
                        .matcher(actualVersion)
                        .matches();
            } else {
                result = actualVersion.equals(version);
            }
            if (negate == result) {
                return false;
            }
        }
        return true;
    }

    /**
     * Interpolates {@code ${key}} references in a path string using user and system properties
     * (user properties take precedence).  References with no matching property are left as-is.
     */
    static String interpolatePath(
            String path, Map<String, String> userProperties, Map<String, String> systemProperties) {
        if (path == null || !path.contains("${")) {
            return path;
        }
        StringBuilder result = new StringBuilder();
        int i = 0;
        while (i < path.length()) {
            int start = path.indexOf("${", i);
            if (start < 0) {
                result.append(path, i, path.length());
                break;
            }
            result.append(path, i, start);
            int end = path.indexOf('}', start + 2);
            if (end < 0) {
                result.append(path, start, path.length());
                break;
            }
            String key = path.substring(start + 2, end);
            String value = userProperties.get(key);
            if (value == null) {
                value = systemProperties.get(key);
            }
            if (value != null) {
                result.append(value);
            } else {
                result.append(path, start, end + 1);
            }
            i = end + 1;
        }
        return result.toString();
    }

    private static boolean isFileActive(
            ActivationFile file, Map<String, String> userProperties, Map<String, String> systemProperties) {
        String exists = file.exists();
        String missing = file.missing();
        boolean hasExists = exists != null && !exists.isEmpty();
        boolean hasMissing = missing != null && !missing.isEmpty();
        if (hasExists) {
            return Files.exists(Path.of(interpolatePath(exists, userProperties, systemProperties)));
        } else if (hasMissing) {
            return !Files.exists(Path.of(interpolatePath(missing, userProperties, systemProperties)));
        }
        return false;
    }
}
