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
package org.apache.maven.cling.invoker.mvnup.goals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import eu.maveniverse.domtrip.Document;
import eu.maveniverse.domtrip.Editor;
import eu.maveniverse.domtrip.Element;
import org.apache.maven.api.cli.mvnup.UpgradeOptions;
import org.apache.maven.api.di.Inject;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Priority;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.model.Build;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.model.Parent;
import org.apache.maven.api.model.Plugin;
import org.apache.maven.api.model.PluginManagement;
import org.apache.maven.cling.invoker.mvnup.UpgradeContext;
import org.apache.maven.impl.JdkSourceLevelSupport;

import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.ARTIFACT_ID;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.BUILD;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.DEPENDENCIES;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.DEPENDENCY;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.DEPENDENCY_MANAGEMENT;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.GROUP_ID;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.PARENT;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.PLUGIN;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.PLUGINS;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.PLUGIN_MANAGEMENT;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.PROPERTIES;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Elements.VERSION;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Plugins.DEFAULT_MAVEN_PLUGIN_GROUP_ID;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Plugins.MAVEN_4_COMPATIBILITY_REASON;
import static eu.maveniverse.domtrip.maven.MavenPomElements.Plugins.MAVEN_PLUGIN_PREFIX;

/**
 * Strategy for upgrading Maven plugins to recommended versions. Handles plugin version upgrades in build/plugins and
 * build/pluginManagement sections.
 */
@Named
@Singleton
@Priority(10)
public class PluginUpgradeStrategy extends AbstractUpgradeStrategy {

    private static final List<PluginUpgrade> PLUGIN_UPGRADES = List.of(
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-compiler-plugin",
                    "3.11.0",
                    "4.0.0-beta-4",
                    "Versions before 3.11 cannot find ErrorProne plug-in under Maven 4 classloading"),
            new PluginUpgrade("org.codehaus.mojo", "exec-maven-plugin", "3.5.0", MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID, "maven-enforcer-plugin", "3.5.0", MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade("org.codehaus.mojo", "flatten-maven-plugin", "1.2.7", MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID, "maven-shade-plugin", "3.5.0", MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-remote-resources-plugin",
                    "3.0.0",
                    MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID, "maven-surefire-plugin", "3.5.2", MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID, "maven-failsafe-plugin", "3.5.2", MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-surefire-report-plugin",
                    "3.5.2",
                    MAVEN_4_COMPATIBILITY_REASON),
            new PluginUpgrade(
                    "net.alchim31.maven",
                    "scala-maven-plugin",
                    "4.9.5",
                    "Versions before 4.9.5 call add() on immutable lists returned by Maven 4 API"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-resources-plugin",
                    "3.3.1",
                    "maven-resources-plugin 4.0.0-beta-1 has API incompatibilities at runtime"
                            + " (NoSuchMethodError: ProjectManager.getResources); use stable 3.3.1"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-jar-plugin",
                    "3.4.1",
                    "4.0.0-beta-1",
                    "Pre-release versions compiled against different Maven 4 API signatures;"
                            + " 3.4.2+ has SOURCE_DATE_EPOCH=0 timestamp rejection and invalid module name"
                            + " validation regressions (apache/maven-jar-plugin#595, #596)"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-install-plugin",
                    "3.1.4",
                    "4.0.0-beta-2",
                    "Pre-release versions compiled against different Maven 4 API signatures"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-deploy-plugin",
                    "3.1.4",
                    "4.0.0-beta-2",
                    "Pre-release versions compiled against different Maven 4 API signatures"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-clean-plugin",
                    "3.5.0",
                    "4.0.0-beta-2",
                    "Pre-release versions compiled against different Maven 4 API signatures"),
            new PluginUpgrade(
                    "org.codehaus.mojo",
                    "jaxb2-maven-plugin",
                    "3.2.0",
                    "Versions before 3.2.0 depend on jaxb-parent:3.0.0 which contains invalid XML rejected by Maven 4"),
            new PluginUpgrade(
                    "io.quarkus", "quarkus-maven-plugin", "3.26.0", "Maven 4 compatibility (Aether API changes)"),
            new PluginUpgrade(
                    "io.quarkus.platform",
                    "quarkus-maven-plugin",
                    "3.26.0",
                    "Maven 4 compatibility (Aether API changes)"),
            new PluginUpgrade(
                    "org.codehaus.gmavenplus",
                    "gmavenplus-plugin",
                    "4.2.0",
                    "Versions before 4.2.0 call mutating methods on immutable lists returned by Maven 4 API"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-war-plugin",
                    "3.4.0",
                    "Older versions use XStream PropertiesConverter which reflects on Properties.defaults field,"
                            + " blocked by JDK 17+ module system"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-ear-plugin",
                    "3.4.0",
                    "Older versions use plexus-archiver reflection blocked by JDK 17+ module system"),
            new PluginUpgrade(
                    "org.apache.felix",
                    "maven-bundle-plugin",
                    "5.1.1",
                    "Versions before 5.1.1 use bndlib < 5.1.0 which has internal collection mutation bugs"
                            + " (FELIX-6259) that throw ConcurrentModificationException on JDK 17+"),
            new PluginUpgrade(
                    "biz.aQute.bnd",
                    "bnd-maven-plugin",
                    "5.1.0",
                    "Versions before 5.1.0 have internal collection mutation bugs (FELIX-6259)"
                            + " that throw ConcurrentModificationException on JDK 17+"),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-checkstyle-plugin",
                    "3.6.0",
                    null,
                    MAVEN_4_COMPATIBILITY_REASON,
                    21),
            new PluginUpgrade(
                    DEFAULT_MAVEN_PLUGIN_GROUP_ID,
                    "maven-toolchains-plugin",
                    "3.2.0",
                    "Versions before 3.2.0 do not have the select-jdk-toolchain goal"));

    private static final List<PluginUpgrade> PLUGIN_DEPENDENCY_UPGRADES = List.of(new PluginUpgrade(
            "org.codehaus.mojo",
            "extra-enforcer-rules",
            "1.4",
            "Versions before 1.4 use a removed DependencyGraphBuilder API incompatible with Maven 4"));

    /**
     * Plugin migrations: old groupId:artifactId → new groupId:artifactId with minimum version.
     * Used for plugins that have been replaced by a different artifact.
     */
    static final List<PluginMigration> PLUGIN_MIGRATIONS = List.of(new PluginMigration(
            "org.scala-tools",
            "maven-scala-plugin",
            "net.alchim31.maven",
            "scala-maven-plugin",
            "4.9.5",
            "Ancient plugin (unmaintained since 2011) calls add() on immutable lists returned by Maven 4 API"));

    @Inject
    public PluginUpgradeStrategy() {}

    @Override
    public boolean isApplicable(UpgradeContext context) {
        UpgradeOptions options = getOptions(context);
        return isOptionEnabled(options, options.plugins(), true);
    }

    @Override
    public String getDescription() {
        return "Upgrading Maven plugins to recommended versions";
    }

    @Override
    public UpgradeResult doApply(UpgradeContext context, Map<Path, Document> pomMap) {
        Set<Path> processedPoms = new HashSet<>();
        Set<Path> modifiedPoms = new HashSet<>();
        Set<Path> errorPoms = new HashSet<>();

        try {
            // Analyze plugins using effective models built from the original POMs.
            // PluginUpgradeStrategy runs first (@Priority(10)), so pomMap is identical
            // to the on-disk project; no temporary copy is needed.
            PluginAnalysisResults analysisResults;
            String unsupportedReason = remoteResolutionUnsupportedReason(context);
            if (unsupportedReason == null) {
                analysisResults = analyzePluginsUsingEffectiveModels(context, pomMap);
            } else {
                context.warning("Skipping effective-model plugin analysis: " + unsupportedReason);
                analysisResults = new PluginAnalysisResults(Map.of(), Map.of());
            }

            // Collect locally declared plugin keys so we can add comments for remote-parent overrides
            Set<String> localPluginKeys = collectLocallyDeclaredPluginKeys(pomMap);

            // Phase 3: Add plugin management and direct overrides to the last local parent in hierarchy
            for (Map.Entry<Path, Document> entry : pomMap.entrySet()) {
                Path pomPath = entry.getKey();
                Document pomDocument = entry.getValue();
                processedPoms.add(pomPath);

                context.info(pomPath + " (checking for plugin upgrades)");
                context.indent();

                try {
                    boolean hasUpgrades = false;

                    // Apply direct plugin upgrades in the document
                    hasUpgrades |= upgradePluginsInDocument(pomDocument, pomMap, context);

                    // Add plugin management based on effective model analysis
                    Set<String> pluginsForManagement =
                            analysisResults.pluginsNeedingManagement().get(pomPath);
                    if (pluginsForManagement != null && !pluginsForManagement.isEmpty()) {
                        hasUpgrades |= addPluginManagementForEffectivePlugins(
                                context, pomDocument, pluginsForManagement, localPluginKeys);
                        context.detail("Added plugin management to " + pomPath + " (target parent for "
                                + pluginsForManagement.size() + " plugins)");
                    }

                    // Add direct plugin overrides in build/plugins for inherited plugins
                    // whose versions cannot be overridden via pluginManagement alone
                    Set<String> pluginsForDirectOverride =
                            analysisResults.pluginsNeedingDirectOverride().get(pomPath);
                    if (pluginsForDirectOverride != null && !pluginsForDirectOverride.isEmpty()) {
                        hasUpgrades |= addDirectPluginOverrides(
                                context, pomDocument, pluginsForDirectOverride, localPluginKeys);
                    }

                    if (hasUpgrades) {
                        modifiedPoms.add(pomPath);
                        logChange(context, "Plugin upgrades");
                    } else {
                        context.success("No plugin upgrades needed");
                    }
                } catch (Exception e) {
                    context.failure("Failed to upgrade plugins: " + e.getMessage());
                    errorPoms.add(pomPath);
                } finally {
                    context.unindent();
                }
            }

        } catch (Exception e) {
            context.failure("Failed to analyze plugins: " + e.getMessage());
            // Mark all POMs as errors
            errorPoms.addAll(pomMap.keySet());
        }

        return new UpgradeResult(processedPoms, modifiedPoms, errorPoms);
    }

    /**
     * Upgrades plugins in the document. Checks both build/plugins and build/pluginManagement/plugins sections. Only
     * processes plugins explicitly defined in the current POM document.
     */
    private boolean upgradePluginsInDocument(Document pomDocument, Map<Path, Document> pomMap, UpgradeContext context) {
        Element root = pomDocument.root();
        boolean hasUpgrades = false;

        // Define the plugins that need to be upgraded for Maven 4 compatibility
        Map<String, PluginUpgradeInfo> pluginUpgrades = getPluginUpgradesMap();

        // Check build/plugins
        Element buildElement = root.childElement(BUILD).orElse(null);
        if (buildElement != null) {
            Element pluginsElement = buildElement.childElement(PLUGINS).orElse(null);
            if (pluginsElement != null) {
                hasUpgrades |= upgradePluginsInSection(
                        pluginsElement, pluginUpgrades, pomDocument, pomMap, BUILD + "/" + PLUGINS, context);
            }

            // Check build/pluginManagement/plugins
            Element pluginManagementElement =
                    buildElement.childElement(PLUGIN_MANAGEMENT).orElse(null);
            if (pluginManagementElement != null) {
                Element managedPluginsElement =
                        pluginManagementElement.childElement(PLUGINS).orElse(null);
                if (managedPluginsElement != null) {
                    hasUpgrades |= upgradePluginsInSection(
                            managedPluginsElement,
                            pluginUpgrades,
                            pomDocument,
                            pomMap,
                            BUILD + "/" + PLUGIN_MANAGEMENT + "/" + PLUGINS,
                            context);
                }
            }
        }

        return hasUpgrades;
    }

    /**
     * Returns the map of plugins that need to be upgraded for Maven 4 compatibility.
     */
    private Map<String, PluginUpgradeInfo> getPluginUpgradesMap() {
        return PLUGIN_UPGRADES.stream()
                .collect(Collectors.toMap(
                        upgrade -> upgrade.groupId() + ":" + upgrade.artifactId(),
                        upgrade -> new PluginUpgradeInfo(
                                upgrade.groupId(),
                                upgrade.artifactId(),
                                upgrade.minVersion(),
                                upgrade.latestPreRelease(),
                                upgrade.minJdk())));
    }

    /**
     * Upgrades plugins in a specific plugins section (either build/plugins or build/pluginManagement/plugins).
     */
    private boolean upgradePluginsInSection(
            Element pluginsElement,
            Map<String, PluginUpgradeInfo> pluginUpgrades,
            Document pomDocument,
            Map<Path, Document> pomMap,
            String sectionName,
            UpgradeContext context) {

        Map<String, PluginMigration> pluginMigrations = getPluginMigrationsMap();

        return pluginsElement
                .childElements(PLUGIN)
                .map(pluginElement -> {
                    boolean upgraded = false;
                    String groupId = getChildText(pluginElement, GROUP_ID);
                    String artifactId = getChildText(pluginElement, ARTIFACT_ID);

                    // Default groupId for Maven plugins
                    if (groupId == null && artifactId != null && artifactId.startsWith(MAVEN_PLUGIN_PREFIX)) {
                        groupId = DEFAULT_MAVEN_PLUGIN_GROUP_ID;
                    }

                    if (groupId != null && artifactId != null) {
                        // Check for plugin migration first (groupId/artifactId change)
                        String pluginKey = groupId + ":" + artifactId;
                        PluginMigration migration = pluginMigrations.get(pluginKey);

                        if (migration != null) {
                            upgraded = migratePlugin(pluginElement, migration, pomDocument, sectionName, context);
                        } else {
                            PluginUpgradeInfo upgrade = pluginUpgrades.get(pluginKey);

                            if (upgrade != null) {
                                upgraded = upgradePluginVersion(
                                        pluginElement, upgrade, pomDocument, pomMap, sectionName, context);
                            }
                        }
                    }

                    upgraded |= upgradePluginDependencies(pluginElement, pomDocument, pomMap, sectionName, context);

                    return upgraded;
                })
                .reduce(false, Boolean::logicalOr);
    }

    /**
     * Upgrades a specific plugin's version if needed.
     */
    private boolean upgradePluginVersion(
            Element pluginElement,
            PluginUpgradeInfo upgrade,
            Document pomDocument,
            Map<Path, Document> pomMap,
            String sectionName,
            UpgradeContext context) {
        Element versionElement = pluginElement.childElement(VERSION).orElse(null);
        String currentVersion;
        boolean isProperty = false;
        String propertyName = null;

        if (versionElement != null) {
            currentVersion = versionElement.textContentTrimmed();
            // Check if version is a property reference
            if (currentVersion.startsWith("${") && currentVersion.endsWith("}")) {
                isProperty = true;
                propertyName = currentVersion.substring(2, currentVersion.length() - 1);
            }
        } else {
            // Plugin version might be inherited from parent or pluginManagement
            context.debug("Plugin " + upgrade.groupId + ":" + upgrade.artifactId
                    + " has no explicit version, may inherit from parent");
            return false;
        }

        // For shade-plugin, check for custom ResourceTransformer implementations before upgrading.
        // Custom transformers may depend on transitive dependencies (e.g. org.jdom:jdom) that
        // are no longer present in newer shade-plugin versions, breaking the build.
        if (isShadePlugin(upgrade.groupId, upgrade.artifactId)) {
            List<String> customTransformers = findCustomTransformerClasses(pluginElement);
            if (!customTransformers.isEmpty()) {
                context.warning("Skipping maven-shade-plugin upgrade: plugin configuration uses custom "
                        + "ResourceTransformer(s) " + customTransformers
                        + " that may depend on transitive dependencies not available in version "
                        + upgrade.minVersion + ". Upgrade manually after verifying compatibility.");
                return false;
            }
        }

        // For maven-bundle-plugin, warn about potential OSGi header regressions when upgrading.
        // Every bndlib major version introduced stricter header validation, so any upgrade from an
        // old version (e.g. 2.x, 3.x, 4.x) to 5.1.1 (bndlib 7.x) may expose latent header issues.
        // The upgrade is still applied — it is required to fix FELIX-6259 (ConcurrentModification-
        // Exception on JDK 17+) — but the user is informed so they can fix their headers if needed.
        if (isBundlePlugin(upgrade.groupId, upgrade.artifactId)) {
            String resolvedVersion =
                    isProperty ? resolvePropertyValue(pomDocument.root(), currentVersion) : currentVersion;
            if (resolvedVersion != null && isVersionBelow(context, resolvedVersion, upgrade.minVersion)) {
                context.warning("Upgrading "
                        + upgrade.groupId
                        + ":"
                        + upgrade.artifactId
                        + " from "
                        + resolvedVersion
                        + " to "
                        + upgrade.minVersion
                        + ": this upgrade spans multiple bndlib major versions, each of which"
                        + " introduced stricter OSGi header validation. If the build fails after"
                        + " the upgrade, check your OSGi bundle headers for compatibility with"
                        + " bndlib 7.x (e.g. empty Bundle-NativeCode values are no longer accepted).");
            }
        }

        // For Quarkus plugins, check the platform version before upgrading.
        // Upgrading quarkus-maven-plugin to 3.x when the project uses Quarkus 2.x
        // causes NoSuchMethodError and build failures.
        if (isQuarkusPlugin(upgrade.groupId, upgrade.artifactId)) {
            String platformVersion = detectQuarkusPlatformVersion(pomDocument);
            if (platformVersion != null) {
                int majorVersion = extractMajorVersion(platformVersion);
                if (majorVersion >= 0 && majorVersion < 3) {
                    context.warning("Skipping quarkus-maven-plugin upgrade: project uses Quarkus platform "
                            + majorVersion + ".x (" + platformVersion
                            + ") which is incompatible with plugin 3.x");
                    return false;
                }
            } else {
                context.warning("Could not determine Quarkus platform version - if the project uses "
                        + "Quarkus 2.x, the plugin upgrade may cause build failures");
            }
        }

        // Check JDK compatibility: if the plugin requires a higher JDK than the project
        // uses, skip the upgrade to avoid UnsupportedClassVersionError at build time.
        if (upgrade.minJdk > 0) {
            int projectJdk = detectProjectJdkVersion(pomDocument);
            if (shouldSkipForJdkIncompatibility(
                    context,
                    upgrade.groupId,
                    upgrade.artifactId,
                    upgrade.minVersion,
                    upgrade.minJdk,
                    projectJdk,
                    sectionName)) {
                return false;
            }
        }

        if (isProperty) {
            // For Quarkus plugins, check if the property is shared with a Quarkus BOM
            if (isQuarkusPlugin(upgrade.groupId, upgrade.artifactId)
                    && isPropertyUsedByQuarkusBom(pomDocument, propertyName)) {
                return decoupleQuarkusPluginVersion(
                        pomDocument, versionElement, propertyName, upgrade, sectionName, context);
            }
            // Update property value if it's below minimum version
            return upgradePropertyVersion(pomDocument, pomMap, propertyName, upgrade, sectionName, context);
        } else {
            // Check for Maven 4 pre-release versions (alpha/beta/rc).
            if (isMaven4PreRelease(currentVersion)) {
                if (upgrade.latestPreRelease != null) {
                    // Upgrade to the latest pre-release (don't downgrade to 3.x).
                    if (isVersionBelow(context, currentVersion, upgrade.latestPreRelease)) {
                        Editor editor = new Editor(pomDocument);
                        editor.setTextContent(versionElement, upgrade.latestPreRelease);
                        context.detail("Upgraded " + upgrade.groupId + ":" + upgrade.artifactId + " from pre-release "
                                + currentVersion + " to " + upgrade.latestPreRelease + " in " + sectionName);
                        return true;
                    } else {
                        context.debug("Plugin " + upgrade.groupId + ":" + upgrade.artifactId + " version "
                                + currentVersion + " is already >= " + upgrade.latestPreRelease);
                    }
                } else {
                    // No stable 4.x pre-release line - downgrade to the stable minVersion.
                    // 4.0.0-beta-x versions compiled against a different API snapshot are
                    // incompatible at runtime; they must be pinned to the stable release.
                    Editor editor = new Editor(pomDocument);
                    editor.setTextContent(versionElement, upgrade.minVersion);
                    context.detail("Downgraded " + upgrade.groupId + ":" + upgrade.artifactId + " from incompatible "
                            + "pre-release " + currentVersion + " to stable " + upgrade.minVersion
                            + " in " + sectionName);
                    return true;
                }
                return false;
            }

            // Direct version comparison and upgrade (for 3.x versions)
            if (isVersionBelow(context, currentVersion, upgrade.minVersion)) {
                Editor editor = new Editor(pomDocument);
                editor.setTextContent(versionElement, upgrade.minVersion);
                context.detail("Upgraded " + upgrade.groupId + ":" + upgrade.artifactId + " from " + currentVersion
                        + " to " + upgrade.minVersion + " in " + sectionName);
                return true;
            } else {
                context.debug("Plugin " + upgrade.groupId + ":" + upgrade.artifactId + " version " + currentVersion
                        + " is already >= " + upgrade.minVersion);
            }
        }

        return false;
    }

    /**
     * Upgrades a property value if it represents a plugin version below the minimum.
     * First checks the current POM's properties, then searches other POMs in the project
     * (e.g., parent POMs) if the property is not found locally.
     */
    private boolean upgradePropertyVersion(
            Document pomDocument,
            Map<Path, Document> pomMap,
            String propertyName,
            PluginUpgradeInfo upgrade,
            String sectionName,
            UpgradeContext context) {
        // First, try the current POM's properties
        if (upgradePropertyInDocument(pomDocument, propertyName, upgrade, sectionName, context)) {
            return true;
        }

        // Check if property exists in the current POM but is already at/above minimum (no upgrade needed).
        // In that case, skip the cross-POM search and the warning - the property IS defined.
        Element currentRoot = pomDocument.root();
        Element currentProps = currentRoot.childElement(PROPERTIES).orElse(null);
        if (currentProps != null && currentProps.childElement(propertyName).isPresent()) {
            return false; // Found in current POM, no upgrade needed
        }

        // Property not in current POM - search other POMs in the project (potential parents only).
        // Restrict to POMs whose path is an ancestor directory of the current POM to avoid
        // mutating sibling or child POMs that happen to define the same property.
        Path currentPomPath = pomMap.entrySet().stream()
                .filter(e -> e.getValue() == pomDocument)
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse(null);
        Path currentDir = currentPomPath != null ? currentPomPath.getParent() : null;

        for (Map.Entry<Path, Document> entry : pomMap.entrySet()) {
            Document otherDoc = entry.getValue();
            if (otherDoc == pomDocument) {
                continue; // Skip the current POM, already checked
            }
            // Only search POMs in ancestor directories (potential Maven parents), not siblings/children.
            if (currentDir != null) {
                Path candidateDir = entry.getKey().getParent();
                if (candidateDir == null || !currentDir.startsWith(candidateDir)) {
                    continue;
                }
            }
            if (upgradePropertyInDocument(otherDoc, propertyName, upgrade, sectionName, context)) {
                return true;
            }
            // Check if property exists in this POM but already at/above minimum
            Element otherRoot = otherDoc.root();
            Element otherProps = otherRoot.childElement(PROPERTIES).orElse(null);
            if (otherProps != null && otherProps.childElement(propertyName).isPresent()) {
                return false; // Found in another POM, no upgrade needed
            }
        }

        // Property not found anywhere in the project
        context.warning("Property " + propertyName + " not found in any project POM properties");
        return false;
    }

    /**
     * Attempts to upgrade a property value in a single document's properties section.
     * Returns {@code true} if the property was found and upgraded, {@code false} otherwise
     * (property not found, or already at/above minimum version).
     */
    private boolean upgradePropertyInDocument(
            Document document,
            String propertyName,
            PluginUpgradeInfo upgrade,
            String sectionName,
            UpgradeContext context) {
        Element root = document.root();
        Element propertiesElement = root.childElement(PROPERTIES).orElse(null);
        if (propertiesElement == null) {
            return false;
        }

        Element propertyElement = propertiesElement.childElement(propertyName).orElse(null);
        if (propertyElement == null) {
            return false;
        }

        Editor editor = new Editor(document);
        String currentVersion = propertyElement.textContentTrimmed();
        // For 4.x pre-release versions, handle specially
        if (isMaven4PreRelease(currentVersion)) {
            if (upgrade.latestPreRelease != null) {
                // Upgrade to the latest pre-release (don't downgrade to 3.x)
                if (isVersionBelow(context, currentVersion, upgrade.latestPreRelease)) {
                    editor.setTextContent(propertyElement, upgrade.latestPreRelease);
                    context.detail("Upgraded property " + propertyName + " (for " + upgrade.groupId + ":"
                            + upgrade.artifactId + ") from pre-release " + currentVersion + " to "
                            + upgrade.latestPreRelease + " in " + sectionName);
                    return true;
                } else {
                    context.debug("Property " + propertyName + " version " + currentVersion + " is already >= "
                            + upgrade.latestPreRelease);
                }
            } else {
                // No stable 4.x pre-release line - downgrade to the stable minVersion
                editor.setTextContent(propertyElement, upgrade.minVersion);
                context.detail("Downgraded property " + propertyName + " (for " + upgrade.groupId + ":"
                        + upgrade.artifactId + ") from incompatible pre-release " + currentVersion
                        + " to stable " + upgrade.minVersion + " in " + sectionName);
                return true;
            }
            return false;
        } else if (isVersionBelow(context, currentVersion, upgrade.minVersion)) {
            editor.setTextContent(propertyElement, upgrade.minVersion);
            context.detail("Upgraded property " + propertyName + " (for " + upgrade.groupId + ":" + upgrade.artifactId
                    + ") from " + currentVersion + " to " + upgrade.minVersion + " in " + sectionName);
            return true;
        } else {
            context.debug(
                    "Property " + propertyName + " version " + currentVersion + " is already >= " + upgrade.minVersion);
        }

        return false;
    }

    /**
     * Migrates a plugin from one groupId:artifactId to another, updating the groupId,
     * artifactId, and version elements. Used for plugins that have been replaced by a
     * different artifact (e.g., org.scala-tools:maven-scala-plugin → net.alchim31.maven:scala-maven-plugin).
     */
    private boolean migratePlugin(
            Element pluginElement,
            PluginMigration migration,
            Document pomDocument,
            String sectionName,
            UpgradeContext context) {
        Editor editor = new Editor(pomDocument);

        // Update groupId
        Element groupIdElement = pluginElement.childElement(GROUP_ID).orElse(null);
        if (groupIdElement != null) {
            editor.setTextContent(groupIdElement, migration.newGroupId());
        }

        // Update artifactId
        Element artifactIdElement = pluginElement.childElement(ARTIFACT_ID).orElse(null);
        if (artifactIdElement != null) {
            editor.setTextContent(artifactIdElement, migration.newArtifactId());
        }

        // Set or update version
        Element versionElement = pluginElement.childElement(VERSION).orElse(null);
        if (versionElement != null) {
            editor.setTextContent(versionElement, migration.minVersion());
        } else {
            DomUtils.insertContentElement(pluginElement, VERSION, migration.minVersion());
        }

        context.detail("Migrated " + migration.oldGroupId() + ":" + migration.oldArtifactId() + " to "
                + migration.newGroupId() + ":" + migration.newArtifactId() + ":" + migration.minVersion() + " in "
                + sectionName + " - " + migration.reason());
        return true;
    }

    /**
     * Returns the map of plugin migrations keyed by old groupId:artifactId.
     */
    private static final Map<String, PluginMigration> PLUGIN_MIGRATIONS_MAP = PLUGIN_MIGRATIONS.stream()
            .collect(Collectors.toMap(
                    migration -> migration.oldGroupId() + ":" + migration.oldArtifactId(), migration -> migration));

    private Map<String, PluginMigration> getPluginMigrationsMap() {
        return PLUGIN_MIGRATIONS_MAP;
    }

    /**
     * Gets the list of plugin migrations.
     */
    public static List<PluginMigration> getPluginMigrations() {
        return PLUGIN_MIGRATIONS;
    }

    /**
     * Upgrades plugin dependencies (e.g., extra-enforcer-rules inside maven-enforcer-plugin).
     */
    private boolean upgradePluginDependencies(
            Element pluginElement,
            Document pomDocument,
            Map<Path, Document> pomMap,
            String sectionName,
            UpgradeContext context) {
        Element dependenciesElement = pluginElement.childElement(DEPENDENCIES).orElse(null);
        if (dependenciesElement == null) {
            return false;
        }

        Map<String, PluginUpgradeInfo> depUpgrades = getPluginDependencyUpgradesMap();

        return dependenciesElement
                .childElements(DEPENDENCY)
                .map(depElement -> {
                    String groupId = getChildText(depElement, GROUP_ID);
                    String artifactId = getChildText(depElement, ARTIFACT_ID);

                    if (groupId != null && artifactId != null) {
                        String depKey = groupId + ":" + artifactId;
                        PluginUpgradeInfo upgrade = depUpgrades.get(depKey);

                        if (upgrade != null) {
                            return upgradePluginVersion(
                                    depElement,
                                    upgrade,
                                    pomDocument,
                                    pomMap,
                                    sectionName + "/plugin/dependencies",
                                    context);
                        }
                    }
                    return false;
                })
                .reduce(false, Boolean::logicalOr);
    }

    private Map<String, PluginUpgradeInfo> getPluginDependencyUpgradesMap() {
        return PLUGIN_DEPENDENCY_UPGRADES.stream()
                .collect(Collectors.toMap(
                        upgrade -> upgrade.groupId() + ":" + upgrade.artifactId(),
                        upgrade -> new PluginUpgradeInfo(
                                upgrade.groupId(),
                                upgrade.artifactId(),
                                upgrade.minVersion(),
                                upgrade.latestPreRelease())));
    }

    /**
     * Checks if a version string is a Maven 4 pre-release version.
     * These versions use API methods that were renamed or removed before the GA release,
     * causing NoSuchMethodError at runtime. They need to be upgraded regardless of the
     * numeric version comparison (since 4.0.0-beta-1 > 3.x in Maven version semantics).
     */
    static boolean isMaven4PreRelease(String version) {
        if (version == null) {
            return false;
        }
        // Match patterns like: 4.0.0-beta-1, 4.0.0-alpha-1, 4.0.0-SNAPSHOT, 4.0.0-beta1
        return version.startsWith("4.0.0-");
    }

    /**
     * Simple version comparison to check if current version is below minimum version. This is a basic implementation
     * that works for most Maven plugin versions.
     */
    private boolean isVersionBelow(UpgradeContext context, String currentVersion, String minVersion) {
        if (currentVersion == null || minVersion == null) {
            return false;
        }
        return getSession().parseVersion(currentVersion).compareTo(getSession().parseVersion(minVersion)) < 0;
    }

    /**
     * Helper method to get child element text.
     */
    private String getChildText(Element parent, String childName) {
        Element child = parent.childElement(childName).orElse(null);
        return child != null ? child.textContentTrimmed() : null;
    }

    /**
     * Gets the list of plugin upgrades to apply.
     */
    public static List<PluginUpgrade> getPluginUpgrades() {
        return PLUGIN_UPGRADES;
    }

    /**
     * Analyzes plugins using effective models built from the temp directory. Returns analysis results with two maps:
     * plugins needing pluginManagement entries and plugins needing direct build/plugins overrides.
     */
    private PluginAnalysisResults analyzePluginsUsingEffectiveModels(
            UpgradeContext context, Map<Path, Document> pomMap) {
        Map<Path, Set<String>> managementResult = new HashMap<>();
        Map<Path, Set<String>> directOverrideResult = new HashMap<>();
        Map<String, PluginUpgrade> basePluginUpgrades = getPluginUpgradesAsMap();
        String shadePluginKey = DEFAULT_MAVEN_PLUGIN_GROUP_ID + ":maven-shade-plugin";

        // Detect the project JDK version, preferring the root POM (shortest path depth).
        // In multi-module projects, child modules may declare a different JDK level,
        // so we sort by path depth to check the root POM first.
        int projectJdk = -1;
        List<Map.Entry<Path, Document>> sortedEntries = pomMap.entrySet().stream()
                .sorted(Comparator.comparingInt(e -> e.getKey().getNameCount()))
                .toList();
        for (Map.Entry<Path, Document> jdkEntry : sortedEntries) {
            projectJdk = detectProjectJdkVersion(jdkEntry.getValue());
            if (projectJdk > 0) {
                break;
            }
        }

        for (Map.Entry<Path, Document> entry : pomMap.entrySet()) {
            Path originalPomPath = entry.getKey();

            try {
                // Per-module check: if this POM or any of its local parent POMs
                // has shade-plugin with custom transformers, exclude shade-plugin
                // from upgrades for this module only
                Map<String, PluginUpgrade> pluginUpgrades = basePluginUpgrades;
                if (hasCustomTransformersInPomOrParents(context, originalPomPath, pomMap)) {
                    pluginUpgrades = new HashMap<>(basePluginUpgrades);
                    pluginUpgrades.remove(shadePluginKey);
                    context.warning("Skipping maven-shade-plugin in effective-model analysis for " + originalPomPath
                            + ": custom ResourceTransformer(s) found in project POMs");
                }

                // Build effective model using Maven 4 API
                PluginAnalysis analysis =
                        analyzeEffectiveModelForPlugins(context, originalPomPath, pluginUpgrades, projectJdk);

                // Determine where to add plugin management (last local parent)
                Path targetPom = findLastLocalParentForPluginManagement(context, originalPomPath, pomMap);

                if (targetPom != null) {
                    managementResult
                            .computeIfAbsent(targetPom, k -> new HashSet<>())
                            .addAll(analysis.needsManagement());
                    directOverrideResult
                            .computeIfAbsent(targetPom, k -> new HashSet<>())
                            .addAll(analysis.needsDirectOverride());

                    if (!analysis.needsManagement().isEmpty()) {
                        context.debug("Will add plugin management to " + targetPom + " for plugins: "
                                + analysis.needsManagement());
                    }
                    if (!analysis.needsDirectOverride().isEmpty()) {
                        context.debug("Will add direct plugin overrides to " + targetPom + " for plugins: "
                                + analysis.needsDirectOverride());
                    }
                }

            } catch (Exception e) {
                context.warning("Failed to analyze effective model for " + originalPomPath + ": " + e.getMessage());
            }
        }

        return new PluginAnalysisResults(managementResult, directOverrideResult);
    }

    /**
     * Checks if a specific POM or any of its local parent POMs (within pomMap)
     * contains a shade-plugin configuration with custom ResourceTransformer implementations.
     * This is a per-module check, unlike a global check across all POMs.
     */
    private boolean hasCustomTransformersInPomOrParents(
            UpgradeContext context, Path pomPath, Map<Path, Document> pomMap) {
        // Check the current POM
        Document doc = pomMap.get(pomPath);
        if (doc != null && hasCustomTransformersInDocument(doc)) {
            return true;
        }

        // Walk up the parent hierarchy within the local pomMap
        if (doc != null) {
            try {
                Model effectiveModel = buildEffectiveModel(context, pomPath);
                Model currentModel = effectiveModel;

                while (currentModel.getParent() != null) {
                    Parent parent = currentModel.getParent();
                    Path parentPath = findParentInPomMap(parent, pomMap);
                    if (parentPath != null) {
                        Document parentDoc = pomMap.get(parentPath);
                        if (parentDoc != null && hasCustomTransformersInDocument(parentDoc)) {
                            return true;
                        }
                        currentModel = buildEffectiveModel(context, parentPath);
                    } else {
                        break;
                    }
                }
            } catch (Exception e) {
                // If we can't resolve parents, be conservative and check just this POM
            }
        }

        return false;
    }

    /**
     * Checks if a single POM document contains a shade-plugin configuration
     * with custom ResourceTransformer implementations.
     */
    private boolean hasCustomTransformersInDocument(Document doc) {
        Element root = doc.root();
        Element buildElement = root.childElement(BUILD).orElse(null);
        if (buildElement != null) {
            // Check both build/plugins and build/pluginManagement/plugins
            return Stream.concat(
                            collectShadePluginElements(
                                    buildElement.childElement(PLUGINS).orElse(null)),
                            collectShadePluginElements(buildElement
                                    .childElement(PLUGIN_MANAGEMENT)
                                    .flatMap(pm -> pm.childElement(PLUGINS))
                                    .orElse(null)))
                    .anyMatch(pluginElement ->
                            !findCustomTransformerClasses(pluginElement).isEmpty());
        }
        return false;
    }

    /**
     * Collects shade-plugin {@code <plugin>} elements from a {@code <plugins>} element.
     */
    private Stream<Element> collectShadePluginElements(Element pluginsElement) {
        if (pluginsElement == null) {
            return Stream.empty();
        }
        return pluginsElement.childElements(PLUGIN).filter(pluginElement -> {
            String groupId = getChildText(pluginElement, GROUP_ID);
            String artifactId = getChildText(pluginElement, ARTIFACT_ID);
            if (groupId == null && artifactId != null && artifactId.startsWith(MAVEN_PLUGIN_PREFIX)) {
                groupId = DEFAULT_MAVEN_PLUGIN_GROUP_ID;
            }
            return isShadePlugin(groupId, artifactId);
        });
    }

    /**
     * Converts PluginUpgradeInfo map to PluginUpgrade map for compatibility.
     */
    private Map<String, PluginUpgrade> getPluginUpgradesAsMap() {
        return PLUGIN_UPGRADES.stream()
                .collect(Collectors.toMap(
                        upgrade -> upgrade.groupId() + ":" + upgrade.artifactId(), upgrade -> upgrade));
    }

    private PluginAnalysis analyzeEffectiveModelForPlugins(
            UpgradeContext context, Path pomPath, Map<String, PluginUpgrade> pluginUpgrades, int projectJdk) {
        Model effectiveModel = buildEffectiveModel(context, pomPath);
        return analyzePluginsFromEffectiveModel(context, effectiveModel, pluginUpgrades, projectJdk);
    }

    /**
     * Analyzes plugins from the effective model and determines which ones need upgrades. Separates plugins into those
     * overridable via pluginManagement and those requiring a direct build/plugins entry (because the version is set
     * explicitly in an inherited parent's build/plugins, not via pluginManagement).
     */
    private PluginAnalysis analyzePluginsFromEffectiveModel(
            UpgradeContext context, Model effectiveModel, Map<String, PluginUpgrade> pluginUpgrades, int projectJdk) {
        Set<String> needsManagement = new HashSet<>();
        Set<String> needsDirectOverride = new HashSet<>();

        Build build = effectiveModel.getBuild();
        if (build != null) {
            // Collect managed plugin versions for comparison
            Map<String, String> managedVersions = new HashMap<>();
            PluginManagement pluginManagement = build.getPluginManagement();
            if (pluginManagement != null) {
                for (Plugin plugin : pluginManagement.getPlugins()) {
                    String pluginKey = getPluginKey(plugin);
                    managedVersions.put(pluginKey, plugin.getVersion());
                }
            }

            // Check build/plugins - these are the actual plugins used in the build
            for (Plugin plugin : build.getPlugins()) {
                String pluginKey = getPluginKey(plugin);
                PluginUpgrade upgrade = pluginUpgrades.get(pluginKey);
                if (upgrade != null) {
                    if (shouldSkipForJdkIncompatibility(
                            context,
                            upgrade.groupId(),
                            upgrade.artifactId(),
                            upgrade.minVersion(),
                            upgrade.minJdk(),
                            projectJdk,
                            "effective model")) {
                        continue;
                    }
                    String effectiveVersion = plugin.getVersion();
                    if (isVersionBelow(context, effectiveVersion, upgrade.minVersion())
                            || (isMaven4PreRelease(effectiveVersion) && upgrade.latestPreRelease() == null)) {
                        needsManagement.add(pluginKey);
                        String managedVersion = managedVersions.get(pluginKey);
                        if (managedVersion == null || !managedVersion.equals(effectiveVersion)) {
                            // Version differs from pluginManagement (or not in PM at all):
                            // the parent sets an explicit version in build/plugins that
                            // pluginManagement alone cannot override
                            needsDirectOverride.add(pluginKey);
                            context.debug("Plugin " + pluginKey + " version " + effectiveVersion
                                    + " has explicit version in inherited build/plugins"
                                    + " - needs direct version override to " + upgrade.minVersion());
                        } else {
                            context.debug("Plugin " + pluginKey + " version " + effectiveVersion
                                    + " is managed via pluginManagement - needs version change to "
                                    + upgrade.minVersion());
                        }
                    }
                }
            }

            // Check build/pluginManagement/plugins for managed-only plugins
            if (pluginManagement != null) {
                for (Plugin plugin : pluginManagement.getPlugins()) {
                    String pluginKey = getPluginKey(plugin);
                    PluginUpgrade upgrade = pluginUpgrades.get(pluginKey);
                    if (upgrade != null && !needsManagement.contains(pluginKey)) {
                        if (shouldSkipForJdkIncompatibility(
                                context,
                                upgrade.groupId(),
                                upgrade.artifactId(),
                                upgrade.minVersion(),
                                upgrade.minJdk(),
                                projectJdk,
                                "effective model")) {
                            continue;
                        }
                        String effectiveVersion = plugin.getVersion();
                        if (isVersionBelow(context, effectiveVersion, upgrade.minVersion())
                                || (isMaven4PreRelease(effectiveVersion) && upgrade.latestPreRelease() == null)) {
                            needsManagement.add(pluginKey);
                            context.debug("Managed plugin " + pluginKey + " version " + effectiveVersion
                                    + " needs version change to " + upgrade.minVersion());
                        }
                    }
                }
            }
        }

        return new PluginAnalysis(needsManagement, needsDirectOverride);
    }

    /**
     * Gets the plugin key (groupId:artifactId) for a plugin, handling default groupId.
     */
    private String getPluginKey(Plugin plugin) {
        String groupId = plugin.getGroupId();
        String artifactId = plugin.getArtifactId();

        // Default groupId for Maven plugins
        if (groupId == null && artifactId != null && artifactId.startsWith(MAVEN_PLUGIN_PREFIX)) {
            groupId = DEFAULT_MAVEN_PLUGIN_GROUP_ID;
        }

        return groupId + ":" + artifactId;
    }

    /**
     * Finds the last local parent in the hierarchy where plugin management should be added. This implements the
     * algorithm: start with the effective model, check if parent is in pomMap, if so continue to its parent, else
     * that's the target.
     */
    private Path findLastLocalParentForPluginManagement(
            UpgradeContext context, Path pomPath, Map<Path, Document> pomMap) {

        Model effectiveModel = buildEffectiveModel(context, pomPath);

        // Start with current POM as the candidate
        Path lastLocalParent = pomPath;

        // Walk up the parent hierarchy
        Model currentModel = effectiveModel;
        while (currentModel.getParent() != null) {
            Parent parent = currentModel.getParent();

            // Check if this parent is in our local pomMap
            Path parentPath = findParentInPomMap(parent, pomMap);
            if (parentPath != null) {
                // Parent is local, so it becomes our new candidate
                lastLocalParent = parentPath;

                currentModel = buildEffectiveModel(context, parentPath);
            } else {
                // Parent is external, stop here
                break;
            }
        }

        context.debug("Last local parent for " + pomPath + " is " + lastLocalParent);
        return lastLocalParent;
    }

    /**
     * Finds a parent POM in the pomMap based on its coordinates.
     */
    private Path findParentInPomMap(Parent parent, Map<Path, Document> pomMap) {
        String parentGroupId = parent.getGroupId();
        String parentArtifactId = parent.getArtifactId();
        String parentVersion = parent.getVersion();

        for (Map.Entry<Path, Document> entry : pomMap.entrySet()) {
            Document doc = entry.getValue();
            Element root = doc.root();

            // Extract GAV from this POM
            String groupId = getChildText(root, GROUP_ID);
            String artifactId = getChildText(root, ARTIFACT_ID);
            String version = getChildText(root, VERSION);

            // Handle inheritance from parent
            Element parentElement = root.childElement(PARENT).orElse(null);
            if (parentElement != null) {
                if (groupId == null) {
                    groupId = getChildText(parentElement, GROUP_ID);
                }
                if (version == null) {
                    version = getChildText(parentElement, VERSION);
                }
            }

            // Check if this POM matches the parent coordinates
            if (parentGroupId.equals(groupId) && parentArtifactId.equals(artifactId) && parentVersion.equals(version)) {
                return entry.getKey();
            }
        }

        return null; // Parent not found in local project
    }

    /**
     * Adds plugin management entries for plugins found through effective model analysis.
     */
    private boolean addPluginManagementForEffectivePlugins(
            UpgradeContext context, Document pomDocument, Set<String> pluginKeys, Set<String> localPluginKeys) {

        Map<String, PluginUpgrade> pluginUpgrades = getPluginUpgradesAsMap();
        boolean hasUpgrades = false;

        Element root = pomDocument.root();

        // Ensure build/pluginManagement/plugins structure exists
        Element buildElement = root.childElement(BUILD).orElse(null);
        if (buildElement == null) {
            buildElement = DomUtils.insertNewElement(BUILD, root);
        }

        Element pluginManagementElement =
                buildElement.childElement(PLUGIN_MANAGEMENT).orElse(null);
        if (pluginManagementElement == null) {
            pluginManagementElement = DomUtils.insertNewElement(PLUGIN_MANAGEMENT, buildElement);
        }

        Element managedPluginsElement =
                pluginManagementElement.childElement(PLUGINS).orElse(null);
        if (managedPluginsElement == null) {
            managedPluginsElement = DomUtils.insertNewElement(PLUGINS, pluginManagementElement);
        }

        // Add plugin management entries for each plugin
        for (String pluginKey : pluginKeys) {
            PluginUpgrade upgrade = pluginUpgrades.get(pluginKey);
            if (upgrade != null) {
                // Check if plugin is already managed
                if (!isPluginAlreadyManagedInElement(managedPluginsElement, upgrade)) {
                    boolean fromRemoteParent = !localPluginKeys.contains(pluginKey);
                    addPluginManagementEntryFromUpgrade(managedPluginsElement, upgrade, context, fromRemoteParent);
                    hasUpgrades = true;
                }
            }
        }

        return hasUpgrades;
    }

    /**
     * Checks if a plugin is already managed in the given plugins element.
     */
    private boolean isPluginAlreadyManagedInElement(Element pluginsElement, PluginUpgrade upgrade) {
        List<Element> pluginElements = pluginsElement.childElements(PLUGIN).toList();
        for (Element pluginElement : pluginElements) {
            String groupId = getChildText(pluginElement, GROUP_ID);
            String artifactId = getChildText(pluginElement, ARTIFACT_ID);

            // Default groupId for Maven plugins
            if (groupId == null && artifactId != null && artifactId.startsWith(MAVEN_PLUGIN_PREFIX)) {
                groupId = DEFAULT_MAVEN_PLUGIN_GROUP_ID;
            }

            if (upgrade.groupId().equals(groupId) && upgrade.artifactId().equals(artifactId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds a plugin management entry from a PluginUpgrade.
     */
    private void addPluginManagementEntryFromUpgrade(
            Element managedPluginsElement, PluginUpgrade upgrade, UpgradeContext context, boolean fromRemoteParent) {
        Element plugin = DomUtils.createPlugin(
                managedPluginsElement, upgrade.groupId(), upgrade.artifactId(), upgrade.minVersion());

        if (fromRemoteParent) {
            new Editor(managedPluginsElement.document())
                    .insertCommentBefore(plugin, " Override version inherited from parent ");
            context.detail("Added plugin management for " + upgrade.groupId() + ":" + upgrade.artifactId() + " version "
                    + upgrade.minVersion() + " (overrides version inherited from parent)");
        } else {
            context.detail("Added plugin management for " + upgrade.groupId() + ":" + upgrade.artifactId() + " version "
                    + upgrade.minVersion() + " (found through effective model analysis)");
        }
    }

    /**
     * Adds direct plugin entries in build/plugins for plugins inherited from remote parents. This is necessary when a
     * parent POM sets an explicit version in its build/plugins that pluginManagement alone cannot override.
     */
    private boolean addDirectPluginOverrides(
            UpgradeContext context, Document pomDocument, Set<String> pluginKeys, Set<String> localPluginKeys) {
        Map<String, PluginUpgrade> pluginUpgrades = getPluginUpgradesAsMap();
        boolean hasUpgrades = false;

        Element root = pomDocument.root();

        Element buildElement = root.childElement(BUILD).orElse(null);
        if (buildElement == null) {
            buildElement = DomUtils.insertNewElement(BUILD, root);
        }

        Element pluginsElement = buildElement.childElement(PLUGINS).orElse(null);
        if (pluginsElement == null) {
            pluginsElement = DomUtils.insertNewElement(PLUGINS, buildElement);
        }

        for (String pluginKey : pluginKeys) {
            PluginUpgrade upgrade = pluginUpgrades.get(pluginKey);
            if (upgrade != null) {
                if (!isPluginAlreadyManagedInElement(pluginsElement, upgrade)) {
                    Element plugin = DomUtils.createPlugin(
                            pluginsElement, upgrade.groupId(), upgrade.artifactId(), upgrade.minVersion());
                    if (!localPluginKeys.contains(pluginKey)) {
                        new Editor(pluginsElement.document())
                                .insertCommentBefore(plugin, " Override version inherited from parent ");
                    }
                    hasUpgrades = true;
                    context.detail("Added " + upgrade.groupId() + ":" + upgrade.artifactId() + " version "
                            + upgrade.minVersion() + " in build/plugins (overrides version locked by parent)");
                }
            }
        }

        return hasUpgrades;
    }

    private Set<String> collectLocallyDeclaredPluginKeys(Map<Path, Document> pomMap) {
        Set<String> localPluginKeys = new HashSet<>();
        for (Document doc : pomMap.values()) {
            Element root = doc.root();
            Element buildElement = root.childElement(BUILD).orElse(null);
            if (buildElement != null) {
                Element pluginsElement = buildElement.childElement(PLUGINS).orElse(null);
                if (pluginsElement != null) {
                    collectPluginKeysFromElement(pluginsElement, localPluginKeys);
                }
                Element pmElement = buildElement.childElement(PLUGIN_MANAGEMENT).orElse(null);
                if (pmElement != null) {
                    Element managedPluginsElement =
                            pmElement.childElement(PLUGINS).orElse(null);
                    if (managedPluginsElement != null) {
                        collectPluginKeysFromElement(managedPluginsElement, localPluginKeys);
                    }
                }
            }
        }
        return localPluginKeys;
    }

    private void collectPluginKeysFromElement(Element pluginsElement, Set<String> keys) {
        pluginsElement.childElements(PLUGIN).forEach(pluginElement -> {
            String groupId = getChildText(pluginElement, GROUP_ID);
            String artifactId = getChildText(pluginElement, ARTIFACT_ID);
            if (groupId == null && artifactId != null && artifactId.startsWith(MAVEN_PLUGIN_PREFIX)) {
                groupId = DEFAULT_MAVEN_PLUGIN_GROUP_ID;
            }
            if (groupId != null && artifactId != null) {
                keys.add(groupId + ":" + artifactId);
            }
        });
    }

    private record PluginAnalysis(Set<String> needsManagement, Set<String> needsDirectOverride) {}

    private record PluginAnalysisResults(
            Map<Path, Set<String>> pluginsNeedingManagement, Map<Path, Set<String>> pluginsNeedingDirectOverride) {}

    /**
     * Checks if the given plugin is the maven-bundle-plugin.
     */
    private boolean isBundlePlugin(String groupId, String artifactId) {
        return "maven-bundle-plugin".equals(artifactId) && "org.apache.felix".equals(groupId);
    }

    /**
     * Checks if the given plugin is the maven-shade-plugin.
     */
    private boolean isShadePlugin(String groupId, String artifactId) {
        return "maven-shade-plugin".equals(artifactId) && DEFAULT_MAVEN_PLUGIN_GROUP_ID.equals(groupId);
    }

    /**
     * The package prefix for standard ResourceTransformer implementations shipped with maven-shade-plugin.
     * Any transformer class not starting with this prefix is considered custom and may depend on
     * transitive dependencies that differ between shade-plugin versions.
     */
    private static final String SHADE_RESOURCE_PACKAGE = "org.apache.maven.plugins.shade.resource.";

    /**
     * Finds custom (non-standard) ResourceTransformer implementation classes in a shade-plugin
     * configuration. Inspects both top-level {@code <configuration>} and per-execution
     * {@code <executions>/<execution>/<configuration>} blocks.
     *
     * <p>A transformer is considered "custom" if its {@code implementation} attribute does not
     * start with {@code org.apache.maven.plugins.shade.resource.}.</p>
     *
     * @param pluginElement the shade-plugin {@code <plugin>} element
     * @return a list of fully-qualified class names of custom transformers, empty if none found
     */
    List<String> findCustomTransformerClasses(Element pluginElement) {
        List<String> customClasses = new ArrayList<>();

        // Check top-level <configuration>
        pluginElement
                .childElement("configuration")
                .ifPresent(config -> collectCustomTransformers(config, customClasses));

        // Check <executions>/<execution>/<configuration>
        pluginElement
                .childElement("executions")
                .ifPresent(executions -> executions
                        .childElements("execution")
                        .forEach(execution -> execution
                                .childElement("configuration")
                                .ifPresent(config -> collectCustomTransformers(config, customClasses))));

        return customClasses;
    }

    /**
     * Collects custom transformer class names from a {@code <configuration>} element.
     * Looks for {@code <transformers>/<transformer implementation="...">} entries.
     */
    private void collectCustomTransformers(Element configElement, List<String> customClasses) {
        configElement
                .childElement("transformers")
                .ifPresent(transformers -> transformers
                        .childElements("transformer")
                        .forEach(transformer -> {
                            String impl = transformer.attribute("implementation");
                            if (impl != null && !impl.isEmpty() && !impl.startsWith(SHADE_RESOURCE_PACKAGE)) {
                                customClasses.add(impl);
                            }
                        }));
    }

    /**
     * Detects the project's JDK version from the POM document.
     * Checks the following sources in order:
     * <ol>
     *   <li>{@code maven.compiler.release} property</li>
     *   <li>{@code maven.compiler.source} property</li>
     *   <li>{@code maven.compiler.target} property</li>
     *   <li>Compiler plugin configuration ({@code <release>} or {@code <source>})</li>
     * </ol>
     *
     * @param pomDocument the POM document to inspect
     * @return the detected JDK major version, or {@code -1} if not found
     */
    int detectProjectJdkVersion(Document pomDocument) {
        Element root = pomDocument.root();

        // Check properties: maven.compiler.release takes precedence, then source, then target
        Element properties = root.childElement(PROPERTIES).orElse(null);
        if (properties != null) {
            for (String propName :
                    List.of("maven.compiler.release", "maven.compiler.source", "maven.compiler.target")) {
                Element propElement = properties.childElement(propName).orElse(null);
                if (propElement != null) {
                    String value = propElement.textContentTrimmed();
                    if (value != null && !value.isEmpty() && !value.startsWith("${")) {
                        int level = JdkSourceLevelSupport.normalizeSourceLevel(value);
                        if (level > 0) {
                            return level;
                        }
                    }
                }
            }
        }

        // Check compiler plugin configuration
        Element build = root.childElement(BUILD).orElse(null);
        if (build != null) {
            int level = detectJdkFromPluginSection(build.childElement(PLUGINS).orElse(null));
            if (level > 0) {
                return level;
            }

            Element pluginManagement = build.childElement(PLUGIN_MANAGEMENT).orElse(null);
            if (pluginManagement != null) {
                level = detectJdkFromPluginSection(
                        pluginManagement.childElement(PLUGINS).orElse(null));
                if (level > 0) {
                    return level;
                }
            }
        }

        return -1;
    }

    private int detectJdkFromPluginSection(Element pluginsElement) {
        if (pluginsElement == null) {
            return -1;
        }

        for (Element plugin : pluginsElement.childElements(PLUGIN).toList()) {
            String artifactId = getChildText(plugin, ARTIFACT_ID);
            String groupId = getChildText(plugin, GROUP_ID);
            if ("maven-compiler-plugin".equals(artifactId)
                    && (groupId == null || groupId.isEmpty() || DEFAULT_MAVEN_PLUGIN_GROUP_ID.equals(groupId))) {
                Element config = plugin.childElement("configuration").orElse(null);
                if (config != null) {
                    // <release> takes precedence
                    Element releaseNode = config.childElement("release").orElse(null);
                    if (releaseNode != null) {
                        String text = releaseNode.textContentTrimmed();
                        if (text != null && !text.isEmpty() && !text.startsWith("${")) {
                            int level = JdkSourceLevelSupport.normalizeSourceLevel(text);
                            if (level > 0) {
                                return level;
                            }
                        }
                    }
                    Element sourceNode = config.childElement("source").orElse(null);
                    if (sourceNode != null) {
                        String text = sourceNode.textContentTrimmed();
                        if (text != null && !text.isEmpty() && !text.startsWith("${")) {
                            int level = JdkSourceLevelSupport.normalizeSourceLevel(text);
                            if (level > 0) {
                                return level;
                            }
                        }
                    }
                }
            }
        }

        return -1;
    }

    /**
     * Checks if the given plugin is a Quarkus Maven plugin.
     */
    private boolean isQuarkusPlugin(String groupId, String artifactId) {
        return "quarkus-maven-plugin".equals(artifactId)
                && ("io.quarkus".equals(groupId) || "io.quarkus.platform".equals(groupId));
    }

    /**
     * Checks whether a plugin upgrade should be skipped because the plugin requires a higher JDK
     * than the project targets. If the plugin has a {@code minJdk} constraint and the project's
     * detected JDK is below it, emits a warning and returns {@code true}.
     *
     * @param context the upgrade context for logging
     * @param groupId the plugin's groupId
     * @param artifactId the plugin's artifactId
     * @param minVersion the target upgrade version
     * @param minJdk the minimum JDK version required by the plugin, or {@code 0} if unrestricted
     * @param projectJdk the project's detected JDK major version, or {@code -1} if unknown
     * @param location description of where the plugin was found (for logging)
     * @return {@code true} if the upgrade should be skipped, {@code false} otherwise
     */
    private boolean shouldSkipForJdkIncompatibility(
            UpgradeContext context,
            String groupId,
            String artifactId,
            String minVersion,
            int minJdk,
            int projectJdk,
            String location) {
        if (minJdk > 0 && projectJdk > 0 && projectJdk < minJdk) {
            context.warning("Skipping " + groupId + ":" + artifactId + " upgrade to " + minVersion + " in " + location
                    + ": plugin requires JDK " + minJdk + " but project targets JDK " + projectJdk);
            return true;
        }
        return false;
    }

    /**
     * Detects the Quarkus platform version used by the project.
     *
     * <p>Checks the following sources in order:
     * <ol>
     *   <li>{@code <dependencyManagement>} for {@code io.quarkus.platform:quarkus-bom}
     *       or {@code io.quarkus:quarkus-bom} - extracts the version (resolving property references)</li>
     *   <li>Properties: {@code quarkus.platform.version}, {@code quarkus.version},
     *       {@code quarkus-plugin.version}</li>
     * </ol>
     *
     * @param pomDocument the POM document to inspect
     * @return the detected Quarkus platform version string, or {@code null} if not found
     */
    String detectQuarkusPlatformVersion(Document pomDocument) {
        Element root = pomDocument.root();

        // 1. Check dependencyManagement for Quarkus BOM
        Element depManagement = root.childElement(DEPENDENCY_MANAGEMENT).orElse(null);
        if (depManagement != null) {
            Element dependencies = depManagement.childElement(DEPENDENCIES).orElse(null);
            if (dependencies != null) {
                String bomVersion = dependencies
                        .childElements(DEPENDENCY)
                        .filter(dep -> {
                            String gid = getChildText(dep, GROUP_ID);
                            String aid = getChildText(dep, ARTIFACT_ID);
                            return ("io.quarkus.platform".equals(gid) || "io.quarkus".equals(gid))
                                    && "quarkus-bom".equals(aid);
                        })
                        .map(dep -> getChildText(dep, VERSION))
                        .filter(v -> v != null && !v.isEmpty())
                        .findFirst()
                        .orElse(null);

                if (bomVersion != null) {
                    // Resolve property reference if needed
                    String resolved = resolvePropertyValue(root, bomVersion);
                    if (resolved != null) {
                        return resolved;
                    }
                }
            }
        }

        // 2. Check well-known properties
        Element propertiesElement = root.childElement(PROPERTIES).orElse(null);
        if (propertiesElement != null) {
            for (String propName : List.of("quarkus.platform.version", "quarkus.version", "quarkus-plugin.version")) {
                Element prop = propertiesElement.childElement(propName).orElse(null);
                if (prop != null) {
                    String value = prop.textContentTrimmed();
                    if (value != null && !value.isEmpty() && !value.startsWith("${")) {
                        return value;
                    }
                }
            }
        }

        return null;
    }

    /**
     * Resolves a version string that may be a property reference (e.g., {@code ${quarkus.version}}).
     * Returns the resolved value, or the original string if not a property reference,
     * or {@code null} if the property cannot be resolved.
     */
    private String resolvePropertyValue(Element root, String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (!value.startsWith("${") || !value.endsWith("}")) {
            return value;
        }
        String propertyName = value.substring(2, value.length() - 1);
        Element propertiesElement = root.childElement(PROPERTIES).orElse(null);
        if (propertiesElement != null) {
            Element prop = propertiesElement.childElement(propertyName).orElse(null);
            if (prop != null) {
                String resolved = prop.textContentTrimmed();
                if (resolved != null && !resolved.isEmpty() && !resolved.startsWith("${")) {
                    return resolved;
                }
            }
        }
        return null;
    }

    /**
     * Extracts the major version number from a version string (e.g., "2" from "2.16.7.Final").
     *
     * @return the major version number, or -1 if it cannot be parsed
     */
    private int extractMajorVersion(String version) {
        if (version == null || version.isEmpty()) {
            return -1;
        }
        String[] parts = version.split("\\.");
        try {
            return Integer.parseInt(parts[0]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Checks if a property is used as the version of a Quarkus BOM in dependencyManagement.
     * Quarkus BOMs are identified by having groupId io.quarkus or io.quarkus.platform,
     * type "pom", and scope "import".
     */
    private boolean isPropertyUsedByQuarkusBom(Document pomDocument, String propertyName) {
        Element root = pomDocument.root();
        String propertyRef = "${" + propertyName + "}";

        Element depManagement = root.childElement(DEPENDENCY_MANAGEMENT).orElse(null);
        if (depManagement == null) {
            return false;
        }
        Element dependencies = depManagement.childElement(DEPENDENCIES).orElse(null);
        if (dependencies == null) {
            return false;
        }

        return dependencies.childElements(DEPENDENCY).anyMatch(dep -> {
            String groupId = getChildText(dep, GROUP_ID);
            String version = getChildText(dep, VERSION);
            String type = getChildText(dep, "type");
            String scope = getChildText(dep, "scope");
            return ("io.quarkus".equals(groupId) || "io.quarkus.platform".equals(groupId))
                    && "pom".equals(type)
                    && "import".equals(scope)
                    && propertyRef.equals(version);
        });
    }

    /**
     * Decouples the Quarkus plugin version from a shared BOM property.
     * Introduces a new property for the plugin version and updates the plugin's version element,
     * leaving the BOM property unchanged.
     */
    private boolean decoupleQuarkusPluginVersion(
            Document pomDocument,
            Element versionElement,
            String sharedPropertyName,
            PluginUpgradeInfo upgrade,
            String sectionName,
            UpgradeContext context) {

        // Resolve the current version from the shared property
        Editor editor = new Editor(pomDocument);
        Element root = editor.root();
        Element propertiesElement = root.childElement(PROPERTIES).orElse(null);
        String currentVersion = null;
        if (propertiesElement != null) {
            Element sharedProp =
                    propertiesElement.childElement(sharedPropertyName).orElse(null);
            if (sharedProp != null) {
                currentVersion = sharedProp.textContentTrimmed();
            }
        }

        if (currentVersion == null) {
            // Property is inherited from parent - we cannot resolve its actual value here,
            // so skip decoupling to avoid introducing a potentially unnecessary property
            // that could downgrade an already-sufficient inherited version.
            context.debug("Shared property " + sharedPropertyName
                    + " not found in current POM (may be inherited) - skipping version decoupling");
            return false;
        }

        if (!isVersionBelow(context, currentVersion, upgrade.minVersion)) {
            context.debug("Quarkus plugin version (via shared property " + sharedPropertyName + ") " + currentVersion
                    + " is already >= " + upgrade.minVersion);
            return false;
        }

        // Introduce a new property for the plugin version
        String newPropertyName = "quarkus-plugin.version";
        if (propertiesElement == null) {
            propertiesElement = DomUtils.insertNewElement(PROPERTIES, root);
        }

        // Add the new property if it doesn't already exist
        Element existingProp = propertiesElement.childElement(newPropertyName).orElse(null);
        if (existingProp != null) {
            // Property already exists - update its value
            editor.setTextContent(existingProp, upgrade.minVersion);
        } else {
            DomUtils.insertContentElement(propertiesElement, newPropertyName, upgrade.minVersion);
        }

        // Update the plugin's version element to reference the new property
        editor.setTextContent(versionElement, "${" + newPropertyName + "}");

        context.detail("Decoupled " + upgrade.groupId + ":" + upgrade.artifactId + " version from shared property "
                + sharedPropertyName + ": introduced " + newPropertyName + "=" + upgrade.minVersion + " in "
                + sectionName);

        // Emit version gap warning
        if (currentVersion != null) {
            emitVersionGapWarning(context, currentVersion, upgrade.minVersion);
        }

        return true;
    }

    /**
     * Emits a warning if the Quarkus platform BOM version is significantly older than the plugin version.
     * Mismatched plugin and platform versions may cause unexpected behavior because the plugin
     * is designed and tested against a specific platform version.
     */
    private void emitVersionGapWarning(UpgradeContext context, String platformVersion, String pluginVersion) {
        // Only warn when there's a meaningful gap (different minor version)
        String platformMinor = extractMinorVersion(platformVersion);
        String pluginMinor = extractMinorVersion(pluginVersion);

        if (platformMinor != null && pluginMinor != null && !platformMinor.equals(pluginMinor)) {
            context.warning("quarkus-maven-plugin upgraded to " + pluginVersion
                    + " for Maven 4 compatibility. Your Quarkus platform is still at " + platformVersion
                    + ". Consider upgrading the platform to match - mismatched plugin and platform"
                    + " versions may cause unexpected behavior.");
        }
    }

    /**
     * Extracts the minor version component (e.g., "26" from "3.26.0").
     */
    private String extractMinorVersion(String version) {
        if (version == null) {
            return null;
        }
        String[] parts = version.split("\\.");
        if (parts.length >= 2) {
            return parts[1];
        }
        return null;
    }

    /**
     * Holds plugin upgrade information for Maven 4 compatibility. This class contains the minimum version requirements
     * for plugins that need to be upgraded to work properly with Maven 4.
     */
    public static class PluginUpgradeInfo {
        /** The Maven groupId of the plugin */
        final String groupId;

        /** The Maven artifactId of the plugin */
        final String artifactId;

        /** The minimum version required for Maven 4 compatibility (for 3.x users) */
        final String minVersion;

        /** The latest available 4.x pre-release version, or null if none exists */
        final String latestPreRelease;

        /** The minimum JDK version required by this plugin, or 0 if any JDK works */
        final int minJdk;

        /**
         * Creates a new plugin upgrade information holder.
         *
         * @param groupId
         *            the Maven groupId of the plugin
         * @param artifactId
         *            the Maven artifactId of the plugin
         * @param minVersion
         *            the minimum version required for Maven 4 compatibility
         * @param latestPreRelease
         *            the latest 4.x pre-release version, or null
         * @param minJdk
         *            the minimum JDK version required by this plugin, or 0 if any JDK works
         */
        PluginUpgradeInfo(String groupId, String artifactId, String minVersion, String latestPreRelease, int minJdk) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.minVersion = minVersion;
            this.latestPreRelease = latestPreRelease;
            this.minJdk = minJdk;
        }

        PluginUpgradeInfo(String groupId, String artifactId, String minVersion, String latestPreRelease) {
            this(groupId, artifactId, minVersion, latestPreRelease, 0);
        }

        PluginUpgradeInfo(String groupId, String artifactId, String minVersion) {
            this(groupId, artifactId, minVersion, null, 0);
        }
    }
}
