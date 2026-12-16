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
package org.apache.log4j;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.apache.logging.log4j.core.LifeCycle;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.test.junit.SetTestProperty;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LogManagerResetConfigurationTest {

    private static final String LOGGER_NAME = LogManagerResetConfigurationTest.class.getName();

    private static LoggerContext currentContext() {
        return (LoggerContext) org.apache.logging.log4j.LogManager.getContext(
                LogManagerResetConfigurationTest.class.getClassLoader(), false);
    }

    private static Properties listAppenderAtDebug() {
        final Properties properties = new Properties();
        properties.setProperty("log4j.rootLogger", "DEBUG, LIST");
        properties.setProperty("log4j.appender.LIST", ListAppender.class.getName());
        properties.setProperty("log4j.appender.LIST.layout", PatternLayout.class.getName());
        properties.setProperty("log4j.appender.LIST.layout.ConversionPattern", "%m");
        return properties;
    }

    @AfterEach
    void restoreConfiguration() {
        currentContext().reconfigure();
    }

    @Test
    @SetTestProperty(key = "log4j1.compatibility", value = "true")
    void logger_obtained_before_reset_follows_the_next_configuration() {
        final Logger earlyLogger = Logger.getLogger(LOGGER_NAME);
        final org.apache.logging.log4j.Logger earlyLog4j2Logger =
                org.apache.logging.log4j.LogManager.getLogger(LOGGER_NAME);
        final LoggerContext contextBefore = currentContext();

        LogManager.resetConfiguration();
        PropertyConfigurator.configure(listAppenderAtDebug());

        assertThat(currentContext()).isSameAs(contextBefore);
        assertThat(contextBefore.getState()).isEqualTo(LifeCycle.State.STARTED);
        assertThat(earlyLogger.isDebugEnabled()).isTrue();
        assertThat(earlyLog4j2Logger.isDebugEnabled()).isTrue();

        earlyLogger.debug("from the Log4j 1 logger");
        earlyLog4j2Logger.debug("from the Log4j 2 logger");
        final ListAppender appender = (ListAppender) Logger.getRootLogger().getAppender("LIST");
        assertThat(appender).isNotNull();
        assertThat(appender.getMessages()).containsExactly("from the Log4j 1 logger", "from the Log4j 2 logger");
    }

    @Test
    @SetTestProperty(key = "log4j1.compatibility", value = "true")
    void logger_obtained_before_a_configuration_with_the_reset_key_follows_it() {
        final Logger earlyLogger = Logger.getLogger(LOGGER_NAME);
        final LoggerContext contextBefore = currentContext();
        final Properties properties = listAppenderAtDebug();
        properties.setProperty("log4j.reset", "true");

        PropertyConfigurator.configure(properties);

        assertThat(currentContext()).isSameAs(contextBefore);
        assertThat(contextBefore.getState()).isEqualTo(LifeCycle.State.STARTED);
        earlyLogger.debug("after the reset key");
        final ListAppender appender = (ListAppender) Logger.getRootLogger().getAppender("LIST");
        assertThat(appender).isNotNull();
        assertThat(appender.getMessages()).containsExactly("after the reset key");
    }

    @Test
    @SetTestProperty(key = "log4j1.compatibility", value = "true")
    @SetTestProperty(key = "log4j.configuration", value = "log4j1-reset.properties")
    void reset_does_not_reload_a_configuration_file_with_the_reset_key() {
        final Logger earlyLogger = Logger.getLogger(LOGGER_NAME);
        final LoggerContext context = currentContext();

        LogManager.resetConfiguration();

        assertThat(currentContext()).isSameAs(context);
        assertThat(context.getState()).isEqualTo(LifeCycle.State.STARTED);
        assertThat(earlyLogger.isDebugEnabled()).isTrue();
        earlyLogger.debug("after the reset");
        assertThat(Logger.getRootLogger().getAppender("LIST")).isNull();
        assertThat(context.getConfiguration().getAppenders()).isEmpty();
    }

    @Test
    void reset_discards_changes_made_in_code_and_keeps_the_context_started() {
        final Logger logger = Logger.getLogger(LOGGER_NAME);
        final LoggerContext contextBefore = currentContext();
        final ListAppender appender = new ListAppender();
        appender.setName("IN_CODE");
        Logger.getRootLogger().addAppender(appender);
        logger.setLevel(Level.FATAL);
        logger.fatal("before the reset");
        assertThat(appender.getEvents()).hasSize(1);

        LogManager.resetConfiguration();

        assertThat(currentContext()).isSameAs(contextBefore);
        assertThat(contextBefore.getState()).isEqualTo(LifeCycle.State.STARTED);
        assertThat(Logger.getRootLogger().getAppender("IN_CODE")).isNull();
        assertThat(logger.getLevel()).isNull();
        assertThat(logger.isEnabledFor(Level.ERROR)).isTrue();
        logger.fatal("after the reset");
        assertThat(appender.getEvents()).hasSize(1);
    }

    @Test
    void basic_configurator_reset_keeps_the_context_started() {
        final org.apache.logging.log4j.Logger earlyLogger = org.apache.logging.log4j.LogManager.getLogger(LOGGER_NAME);
        final LoggerContext contextBefore = currentContext();

        BasicConfigurator.resetConfiguration();

        assertThat(currentContext()).isSameAs(contextBefore);
        assertThat(contextBefore.getState()).isEqualTo(LifeCycle.State.STARTED);
        assertThat(earlyLogger.isErrorEnabled()).isTrue();
    }

    @Test
    void reset_reloads_the_log4j2_configuration_without_compatibility() {
        final LoggerContext context = currentContext();

        LogManager.resetConfiguration();

        assertThat(context.getState()).isEqualTo(LifeCycle.State.STARTED);
        assertThat(context.getConfiguration().getAppenders()).isNotEmpty();
    }

    @Test
    @SetTestProperty(key = "log4j1.compatibility", value = "true")
    void reset_stops_a_configured_file_appender_and_releases_its_file(@TempDir final Path directory)
            throws IOException {
        final Path file = directory.resolve("reset.log");
        final Properties properties = new Properties();
        properties.setProperty("log4j.rootLogger", "DEBUG, FILE");
        properties.setProperty("log4j.appender.FILE", "org.apache.log4j.FileAppender");
        properties.setProperty("log4j.appender.FILE.File", file.toString());
        properties.setProperty("log4j.appender.FILE.layout", PatternLayout.class.getName());
        properties.setProperty("log4j.appender.FILE.layout.ConversionPattern", "%m%n");
        PropertyConfigurator.configure(properties);
        final Logger logger = Logger.getLogger(LOGGER_NAME);
        logger.info("before the reset");
        final org.apache.logging.log4j.core.Appender coreAppender =
                currentContext().getConfiguration().getAppenders().get("FILE");
        assertThat(coreAppender).isNotNull();
        assertThat(coreAppender.isStarted()).isTrue();

        LogManager.resetConfiguration();

        assertThat(coreAppender.isStopped()).isTrue();
        assertThat(currentContext().getConfiguration().getAppenders()).doesNotContainKey("FILE");
        logger.info("after the reset");
        assertThat(Files.readAllLines(file)).containsExactly("before the reset");
        Files.delete(file);
        assertThat(file).doesNotExist();
    }
}
