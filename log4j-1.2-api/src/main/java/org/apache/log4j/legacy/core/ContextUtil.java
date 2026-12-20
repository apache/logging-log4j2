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
package org.apache.log4j.legacy.core;

import java.util.Properties;
import org.apache.log4j.config.PropertiesConfiguration;
import org.apache.logging.log4j.core.config.ConfigurationFactory;
import org.apache.logging.log4j.spi.LoggerContext;
import org.apache.logging.log4j.util.PropertiesUtil;

/**
 * Delegates to {@code LoggerContext} methods implemented by {@code log4j-core} if appropriate.
 */
public final class ContextUtil {

    /**
     * Delegates to {@link org.apache.logging.log4j.core.LoggerContext#reconfigure()} if appropriate.
     *
     * @param loggerContext The target logger context.
     */
    public static void reconfigure(final LoggerContext loggerContext) {
        if (loggerContext instanceof org.apache.logging.log4j.core.LoggerContext) {
            ((org.apache.logging.log4j.core.LoggerContext) loggerContext).reconfigure();
        }
    }

    /**
     * Resets the configuration of the given context without stopping it, so loggers obtained
     * before the reset keep working and pick up a later reconfiguration. With
     * {@code log4j1.compatibility} enabled the context is reset to the Log4j 1 defaults (root
     * logger at {@code DEBUG}, no appenders); without it, the application's Log4j 2 configuration
     * is reloaded instead of being replaced by the empty Log4j 1 configuration, since
     * {@code PropertyConfigurator} calls are ignored in that mode.
     *
     * @param loggerContext The target logger context.
     */
    public static void resetConfiguration(final LoggerContext loggerContext) {
        if (loggerContext instanceof org.apache.logging.log4j.core.LoggerContext) {
            final org.apache.logging.log4j.core.LoggerContext coreContext =
                    (org.apache.logging.log4j.core.LoggerContext) loggerContext;
            if (!PropertiesUtil.getProperties().getBooleanProperty(ConfigurationFactory.LOG4J1_EXPERIMENTAL)) {
                coreContext.reconfigure();
                return;
            }
            final Properties properties = new Properties();
            properties.setProperty("log4j.rootLogger", "DEBUG");
            final PropertiesConfiguration configuration = new PropertiesConfiguration(coreContext, properties);
            coreContext.reconfigure(configuration);
        }
    }

    /**
     * Delegates to {@link org.apache.logging.log4j.core.LoggerContext#close()} if appropriate.
     *
     * @param loggerContext The target logger context.
     */
    public static void shutdown(final LoggerContext loggerContext) {
        if (loggerContext instanceof org.apache.logging.log4j.core.LoggerContext) {
            ((org.apache.logging.log4j.core.LoggerContext) loggerContext).close();
        }
    }

    private ContextUtil() {}
}
