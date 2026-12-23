/*
 * Licensed to the Apache Software Foundation (ASF) under one or more
 * contributor license agreements.  See the NOTICE file distributed with
 * this work for additional information regarding copyright ownership.
 * The ASF licenses this file to you under the Apache License, Version 2.0
 * (the "License"); you may not use this file except in compliance with
 * the License.  You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.logging.log4j.core.config;

import static org.junit.jupiter.api.Assertions.assertSame;

import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.builder.api.Component;
import org.apache.logging.log4j.core.config.builder.api.ConfigurationBuilderFactory;
import org.apache.logging.log4j.core.config.json.JsonConfiguration;
import org.apache.logging.log4j.core.config.properties.PropertiesConfiguration;
import org.apache.logging.log4j.core.config.yaml.YamlConfiguration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ReconfigureKeepsSubclassTest {

    private static ConfigurationSource source(final String resource) throws Exception {
        return ConfigurationSource.fromUri(
                ReconfigureKeepsSubclassTest.class.getResource(resource).toURI());
    }

    @Test
    @Tag("json")
    void jsonSubclassKeepsItsClass() throws Exception {
        final Reconfigurable child = new JsonSubclass(null, source("/log4j-test1.json"));

        assertSame(JsonSubclass.class, child.reconfigure().getClass());
    }

    @Test
    @Tag("yaml")
    void yamlSubclassKeepsItsClass() throws Exception {
        final Reconfigurable child = new YamlSubclass(null, source("/log4j-test1.yaml"));

        assertSame(YamlSubclass.class, child.reconfigure().getClass());
    }

    @Test
    void propertiesSubclassKeepsItsClass() throws Exception {
        final Reconfigurable child = ConfigurationBuilderFactory.newConfigurationBuilder(PropertiesSubclass.class)
                .setConfigurationSource(source("/log4j2-properties.properties"))
                .build(false);

        assertSame(PropertiesSubclass.class, child.reconfigure().getClass());
    }

    @Test
    void propertiesSubclassWithAnotherConstructorBecomesPropertiesConfiguration() throws Exception {
        final Reconfigurable child =
                new OtherConstructorProperties(null, source("/log4j2-properties.properties"), new Component(), "other");

        assertSame(PropertiesConfiguration.class, child.reconfigure().getClass());
    }

    private static final class JsonSubclass extends JsonConfiguration {
        JsonSubclass(final LoggerContext loggerContext, final ConfigurationSource source) {
            super(loggerContext, source);
        }
    }

    private static final class YamlSubclass extends YamlConfiguration {
        YamlSubclass(final LoggerContext loggerContext, final ConfigurationSource source) {
            super(loggerContext, source);
        }
    }

    public static final class PropertiesSubclass extends PropertiesConfiguration {
        public PropertiesSubclass(
                final LoggerContext loggerContext, final ConfigurationSource source, final Component root) {
            super(loggerContext, source, root);
        }
    }

    private static final class OtherConstructorProperties extends PropertiesConfiguration {
        OtherConstructorProperties(
                final LoggerContext loggerContext,
                final ConfigurationSource source,
                final Component root,
                final String label) {
            super(loggerContext, source, root);
        }
    }
}
