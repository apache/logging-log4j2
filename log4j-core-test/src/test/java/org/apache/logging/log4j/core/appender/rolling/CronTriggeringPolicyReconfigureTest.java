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
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.logging.log4j.core.config.ConfigurationScheduler;
import org.apache.logging.log4j.core.config.CronScheduledFuture;
import org.apache.logging.log4j.core.config.NullConfiguration;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.apache.logging.log4j.core.util.CronExpression;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tests the triggers of {@link CronTriggeringPolicy} around a reconfiguration. */
class CronTriggeringPolicyReconfigureTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @TempDir
    private Path dir;

    @Test
    void keepsArchiveWhenFireTimePassesDuringReconfiguration() throws Exception {
        final ManualScheduler oldScheduler = new ManualScheduler();
        final ManualScheduler newScheduler = new ManualScheduler();
        final Path active = Files.write(dir.resolve("app.log"), "before-reconfiguration\n".getBytes(UTF_8));
        final TestManager manager = new TestManager(active, cronPolicy(oldScheduler));
        manager.initialize();
        // The fire time passes after the new policy scheduled its trigger, while the old trigger is still scheduled.
        final Thread oldTrigger = new Thread(oldScheduler::fire);
        newScheduler.afterSchedule = () -> startAndAwaitCompletionOrBlocking(oldTrigger);

        manager.updateData(new RollingFileManager.FactoryData(
                datePattern(), cronPolicy(newScheduler), strategy(), new NullConfiguration()));
        oldTrigger.join(TIMEOUT.toMillis());
        assertThat(oldTrigger.isAlive()).isFalse();
        manager.log("between-triggers");
        newScheduler.fire();
        manager.log("after-triggers");
        manager.close();

        assertThat(Files.readAllLines(active)).containsExactly("after-triggers");
        assertThat(allLines())
                .containsExactlyInAnyOrder("before-reconfiguration", "between-triggers", "after-triggers");
    }

    @Test
    void rollsOverWhenNestedInCompositePolicy() throws Exception {
        final ManualScheduler scheduler = new ManualScheduler();
        final Path active = Files.write(dir.resolve("app.log"), "before-trigger\n".getBytes(UTF_8));
        final TestManager manager =
                new TestManager(active, CompositeTriggeringPolicy.createPolicy(cronPolicy(scheduler)));
        manager.initialize();

        scheduler.fire();
        manager.close();

        assertThat(Files.readAllLines(active)).isEmpty();
        assertThat(allLines()).containsExactly("before-trigger");
    }

    private List<String> allLines() throws IOException {
        final List<String> lines = new ArrayList<>();
        try (final Stream<Path> files = Files.list(dir)) {
            for (final Path file : files.collect(Collectors.toList())) {
                lines.addAll(Files.readAllLines(file));
            }
        }
        return lines;
    }

    private String datePattern() {
        return dir + "/app-%d{yyyy-MM-dd}.log";
    }

    private static CronTriggeringPolicy cronPolicy(final ConfigurationScheduler scheduler) {
        final NullConfiguration configuration = new NullConfiguration() {
            @Override
            public ConfigurationScheduler getScheduler() {
                return scheduler;
            }
        };
        return CronTriggeringPolicy.createPolicy(configuration, "false", "0 0 0 * * ?");
    }

    private static RolloverStrategy strategy() {
        return DefaultRolloverStrategy.newBuilder()
                .setConfig(new NullConfiguration())
                .build();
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

    /** A scheduler whose cron task runs only when the test fires it. */
    private static final class ManualScheduler extends ConfigurationScheduler {

        // Fixed per test run, so that all triggers belong to the same fire time.
        private Date fireTime;
        private Runnable trigger;
        private Runnable afterSchedule = () -> {};

        @Override
        public CronScheduledFuture<?> scheduleWithCron(
                final CronExpression cronExpression, final Date startDate, final Runnable command) {
            fireTime = cronExpression.getNextValidTimeAfter(startDate);
            trigger = command;
            final CronScheduledFuture<Object> future = new CronScheduledFuture<>(mock(ScheduledFuture.class), fireTime);
            afterSchedule.run();
            return future;
        }

        private void fire() {
            trigger.run();
        }
    }

    private final class TestManager extends RollingFileManager {

        private TestManager(final Path active, final TriggeringPolicy policy) throws IOException {
            super(
                    null,
                    active.toString(),
                    datePattern(),
                    Files.newOutputStream(active, StandardOpenOption.APPEND),
                    true,
                    false,
                    0,
                    System.currentTimeMillis(),
                    policy,
                    strategy(),
                    null,
                    PatternLayout.createDefaultLayout(),
                    null,
                    null,
                    null,
                    false,
                    ByteBuffer.allocate(8192));
        }

        private void log(final String text) {
            final byte[] bytes = (text + "\n").getBytes(UTF_8);
            writeBytes(bytes, 0, bytes.length);
            flush();
        }
    }
}
