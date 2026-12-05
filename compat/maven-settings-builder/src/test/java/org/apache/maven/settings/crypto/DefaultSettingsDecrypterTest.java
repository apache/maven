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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.apache.maven.settings.Proxy;
import org.apache.maven.settings.Server;
import org.codehaus.plexus.components.secdispatcher.SecDispatcherException;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Deprecated
class DefaultSettingsDecrypterTest {

    @Test
    void testDecryptionDoesNotMutateCallerObjects() {
        String ciphertext = "{COQLCE6DU6GtcS5P=}";

        Server server = new Server();
        server.setId("test-server");
        server.setPassword(ciphertext);

        Proxy proxy = new Proxy();
        proxy.setId("test-proxy");
        proxy.setPassword(ciphertext);

        DefaultSettingsDecryptionRequest request = new DefaultSettingsDecryptionRequest();
        request.setServers(new ArrayList<>(List.of(server)));
        request.setProxies(new ArrayList<>(List.of(proxy)));

        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(new MavenSecDispatcher(Map.of()));
        SettingsDecryptionResult result = decrypter.decrypt(request);

        // decryption state (including plaintext on success) must only ever land in the
        // result copies, never in the caller's live settings objects
        assertNotSame(server, result.getServers().get(0));
        assertNotSame(proxy, result.getProxies().get(0));
        assertEquals(ciphertext, server.getPassword());
        assertEquals(ciphertext, proxy.getPassword());
        assertEquals("test-proxy", result.getProxies().get(0).getId());
    }

    /** Creates a {@link MavenSecDispatcher} stub that simulates decryption by stripping {@code {...}} braces. */
    private static MavenSecDispatcher simulatedDispatcher() {
        return new MavenSecDispatcher(Map.of()) {
            @Override
            public String decrypt(String str) throws SecDispatcherException {
                if (str != null && str.startsWith("{") && str.endsWith("}")) {
                    return "decrypted:" + str.substring(1, str.length() - 1);
                }
                return str;
            }
        };
    }

    @Test
    void httpHeaderValuesAreDecrypted() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(simulatedDispatcher());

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

    @Test
    void plainHttpHeaderValuesPassThrough() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(new MavenSecDispatcher(Map.of()));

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

    @Test
    void serverWithoutHttpHeadersIsNotAffected() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(new MavenSecDispatcher(Map.of()));

        Server server = new Server();
        server.setId("simple");
        // no configuration set

        DefaultSettingsDecryptionRequest request = new DefaultSettingsDecryptionRequest();
        request.setServers(Collections.singletonList(server));

        SettingsDecryptionResult result = decrypter.decrypt(request);

        assertTrue(result.getProblems().isEmpty());
        assertEquals("simple", result.getServers().get(0).getId());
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
        if (config == null) {
            return null;
        }
        Xpp3Dom httpHeaders = config.getChild("httpHeaders");
        if (httpHeaders == null) {
            return null;
        }
        for (Xpp3Dom property : httpHeaders.getChildren("property")) {
            Xpp3Dom nameNode = property.getChild("name");
            Xpp3Dom valueNode = property.getChild("value");
            if (nameNode != null && headerName.equals(nameNode.getValue()) && valueNode != null) {
                return valueNode.getValue();
            }
        }
        return null;
    }
}
