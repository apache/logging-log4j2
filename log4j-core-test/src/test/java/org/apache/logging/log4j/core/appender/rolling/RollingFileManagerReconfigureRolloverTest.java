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
package org.apache.logging.log4j.core.appender.rolling;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.impl.Log4jLogEvent;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Tests rollovers that happen while a {@link RollingFileManager} is being reconfigured.
 *
 * @see <a href="https://github.com/apache/logging-log4j2/issues/4626">Issue #4626</a>
 */
class RollingFileManagerReconfigureRolloverTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @TempDir
    private Path dir;

    @Test
    void keepsArchiveWhenRolloverRacesWithPolicyInitialization() throws Exception {
        final Path active = Files.write(dir.resolve("app.log"), "events-from-two-days-ago\n".getBytes(UTF_8));
        final HookedManager manager = new HookedManager(
                active,
                datePattern("app"),
                Instant.now().minus(Duration.ofDays(2)).toEpochMilli(),
                timeBasedPolicy(),
                strategy());
        manager.initialize();
        final Thread logging = new Thread(() -> manager.log("today-first"));
        manager.afterFileTimeRead = () -> startAndAwaitCompletionOrBlocking(logging);

        manager.setTriggeringPolicy(timeBasedPolicy());
        logging.join(TIMEOUT.toMillis());
        manager.log("today-second");
        manager.close();

        final List<String> lines = new ArrayList<>();
        try (final Stream<Path> files = Files.list(dir)) {
            for (final Path file : files.collect(Collectors.toList())) {
                lines.addAll(Files.readAllLines(file));
            }
        }
        assertThat(lines).containsExactlyInAnyOrder("events-from-two-days-ago", "today-first", "today-second");
    }

    @Test
    void neverRollsOverWithTheStrategyAndPatternOfDifferentConfigurations() throws Exception {
        final Path active = Files.createFile(dir.resolve("app.log"));
        final List<String> rollovers = new ArrayList<>();
        final HookedManager manager = new HookedManager(
                active,
                datePattern("old"),
                System.currentTimeMillis(),
                new AlwaysTriggeringPolicy(),
                recordingStrategy("old", rollovers));
        manager.initialize();
        final Thread logging = new Thread(() -> manager.log("event"));
        manager.beforePatternProcessorUpdate = () -> startAndAwaitCompletionOrBlocking(logging);

        manager.updateData(new RollingFileManager.FactoryData(
                datePattern("new"),
                new AlwaysTriggeringPolicy(),
                recordingStrategy("new", rollovers),
                new NullConfiguration()));
        logging.join(TIMEOUT.toMillis());
        manager.close();

        assertThat(rollovers).containsExactly("new strategy, " + datePattern("new"));
    }

    @Test
    void stopsTheReplacedPolicyWithoutHoldingTheManagerMonitor() throws Exception {
        final Path active = Files.createFile(dir.resolve("app.log"));
        final AtomicBoolean heldDuringStop = new AtomicBoolean(true);
        final HookedManager[] manager = new HookedManager[1];
        final class StopObservingPolicy extends AlwaysTriggeringPolicy {
            @Override
            public void stop() {
                heldDuringStop.set(Thread.holdsLock(manager[0]));
            }
        }
        manager[0] = new HookedManager(
                active, datePattern("app"), System.currentTimeMillis(), new StopObservingPolicy(), strategy());
        manager[0].initialize();

        manager[0].updateData(new RollingFileManager.FactoryData(
                datePattern("app"), new AlwaysTriggeringPolicy(), strategy(), new NullConfiguration()));

        assertThat(heldDuringStop).isFalse();
        manager[0].close();
    }

    private String datePattern(final String prefix) {
        return dir + "/" + prefix + "-%d{yyyy-MM-dd}.log";
    }

    private static TimeBasedTriggeringPolicy timeBasedPolicy() {
        return TimeBasedTriggeringPolicy.newBuilder().build();
    }

    private static RolloverStrategy strategy() {
        return DefaultRolloverStrategy.newBuilder()
                .setConfig(new NullConfiguration())
                .build();
    }

    private static RolloverStrategy recordingStrategy(final String name, final List<String> rollovers) {
        return manager -> {
            rollovers.add(name + " strategy, " + manager.getPatternProcessor().getPattern());
            return null;
        };
    }

    /** Starts the thread and returns once it either finished or waits for a monitor held by the current thread. */
    private static void startAndAwaitCompletionOrBlocking(final Thread thread) {
        final long currentThreadId = Thread.currentThread().getId();
        thread.start();
        await().atMost(TIMEOUT).until(() -> !thread.isAlive() || isBlockedBy(thread, currentThreadId));
    }

    private static boolean isBlockedBy(final Thread thread, final long ownerId) {
        final ThreadInfo info = ManagementFactory.getThreadMXBean().getThreadInfo(thread.getId());
        return info != null && info.getLockOwnerId() == ownerId;
    }

    private static class AlwaysTriggeringPolicy extends AbstractTriggeringPolicy {

        @Override
        public void initialize(final RollingFileManager manager) {}

        @Override
        public boolean isTriggeringEvent(final LogEvent event) {
            return true;
        }
    }

    private static final class HookedManager extends RollingFileManager {

        private Runnable afterFileTimeRead;
        private Runnable beforePatternProcessorUpdate;

        private HookedManager(
                final Path active,
                final String pattern,
                final long fileTime,
                final TriggeringPolicy policy,
                final RolloverStrategy strategy)
                throws IOException {
            super(
                    null,
                    active.toString(),
                    pattern,
                    newAppendingStream(active),
                    true,
                    false,
                    0,
                    fileTime,
                    policy,
                    strategy,
                    null,
                    PatternLayout.createDefaultLayout(),
                    null,
                    null,
                    null,
                    false,
                    ByteBuffer.allocate(8192));
        }

        private static OutputStream newAppendingStream(final Path path) throws IOException {
            return Files.newOutputStream(path, StandardOpenOption.APPEND);
        }

        @Override
        public long getFileTime() {
            final long fileTime = super.getFileTime();
            final Runnable hook = afterFileTimeRead;
            afterFileTimeRead = null;
            if (hook != null) {
                hook.run();
            }
            return fileTime;
        }

        @Override
        public void setPatternProcessor(final PatternProcessor patternProcessor) {
            final Runnable hook = beforePatternProcessorUpdate;
            beforePatternProcessorUpdate = null;
            if (hook != null) {
                hook.run();
            }
            super.setPatternProcessor(patternProcessor);
        }

        private void log(final String text) {
            checkRollover(Log4jLogEvent.newBuilder()
                    .setTimeMillis(System.currentTimeMillis())
                    .build());
            final byte[] bytes = (text + "\n").getBytes(UTF_8);
            writeBytes(bytes, 0, bytes.length);
            flush();
        }
    }
}
