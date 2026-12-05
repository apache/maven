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
package org.apache.maven.settings.crypto;

import java.util.Collections;

import org.apache.maven.settings.Server;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;
import org.sonatype.plexus.components.sec.dispatcher.SecDispatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link DefaultSettingsDecrypter}, focused on httpHeaders decryption.
 */
class DefaultSettingsDecrypterTest {

    /** A dispatcher that strips braces to simulate decryption. */
    private static final SecDispatcher SIMULATED = str -> {
        if (str != null && str.startsWith("{") && str.endsWith("}")) {
            return "decrypted:" + str.substring(1, str.length() - 1);
        }
        return str;
    };

    /**
     * Verifies that httpHeaders property values are decrypted by the settings decrypter,
     * so that bearer tokens and custom token headers stored with {@code mvn --encrypt-password}
     * are usable by the HTTP transports without a settings schema change.
     */
    @Test
    void httpHeaderValuesAreDecrypted() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(SIMULATED);

        Server server = serverWithHeader("gitlab", "Private-Token", "{my-encrypted-token}");

        DefaultSettingsDecryptionRequest request = new DefaultSettingsDecryptionRequest();
        request.setServers(Collections.singletonList(server));

        SettingsDecryptionResult result = decrypter.decrypt(request);

        assertTrue(result.getProblems().isEmpty(), "no decryption problems expected");
        assertEquals(
                "decrypted:my-encrypted-token",
                headerValue(result.getServers().get(0), "Private-Token"),
                "header value should be decrypted");
    }

    /**
     * Verifies that plain-text httpHeaders values pass through unchanged and no problems are reported.
     */
    @Test
    void plainHttpHeaderValuesPassThrough() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(SIMULATED);

        Server server = serverWithHeader("internal", "Authorization", "Bearer plain-token");

        DefaultSettingsDecryptionRequest request = new DefaultSettingsDecryptionRequest();
        request.setServers(Collections.singletonList(server));

        SettingsDecryptionResult result = decrypter.decrypt(request);

        assertTrue(result.getProblems().isEmpty());
        assertEquals(
                "Bearer plain-token",
                headerValue(result.getServers().get(0), "Authorization"),
                "plain value should pass through unchanged");
    }

    /**
     * Verifies that a server without httpHeaders configuration is left untouched.
     */
    @Test
    void serverWithoutHttpHeadersIsNotAffected() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(SIMULATED);

        Server server = new Server();
        server.setId("simple");
        server.setPassword("{encrypted-password}");

        DefaultSettingsDecryptionRequest request = new DefaultSettingsDecryptionRequest();
        request.setServers(Collections.singletonList(server));

        SettingsDecryptionResult result = decrypter.decrypt(request);

        assertTrue(result.getProblems().isEmpty());
        assertEquals("decrypted:encrypted-password", result.getServers().get(0).getPassword());
    }

    private static Server serverWithHeader(String id, String headerName, String headerValue) {
        Server server = new Server();
        server.setId(id);

        Xpp3Dom config = new Xpp3Dom("configuration");
        Xpp3Dom httpHeaders = new Xpp3Dom("httpHeaders");
        config.addChild(httpHeaders);

        Xpp3Dom property = new Xpp3Dom("property");
        Xpp3Dom nameNode = new Xpp3Dom("name");
        nameNode.setValue(headerName);
        Xpp3Dom valueNode = new Xpp3Dom("value");
        valueNode.setValue(headerValue);
        property.addChild(nameNode);
        property.addChild(valueNode);
        httpHeaders.addChild(property);

        server.setConfiguration(config);
        return server;
    }

    private static String headerValue(Server server, String headerName) {
        Xpp3Dom config = (Xpp3Dom) server.getConfiguration();
        for (Xpp3Dom property : config.getChild("httpHeaders").getChildren("property")) {
            if (headerName.equals(property.getChild("name").getValue())) {
                return property.getChild("value").getValue();
            }
        }
        return null;
    }
}
