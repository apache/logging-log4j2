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
package org.apache.logging.log4j.message;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.apache.logging.log4j.message.ParameterFormatter.MessagePatternAnalysis;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * Measures how much of parameterized message formatting is spent analyzing the pattern, which bounds what
 * precompiling message patterns could save.
 */
// This benchmark is not in the perf.jmh package because it tests the package-protected ParameterFormatter class.
//
// Compare `analyzeAndFormat` with `formatPreanalyzed`: the difference is what reusing an analysis saves.
// Code specialized for a single pattern could also drop the loop in `formatMessage`, which this does not measure.
//
// The arguments are short strings, which are about as cheap to format as arguments get,
// so the share of time spent in analysis is close to its upper bound.
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class MessagePatternAnalysisBenchmark {

    @Param({"0", "1", "3", "9"})
    private int placeholderCount;

    // Length of the literal text preceding each placeholder
    @Param({"2", "8", "64"})
    private int literalLength;

    // Whether an escaped placeholder precedes each placeholder
    @Param({"false", "true"})
    private boolean escaped;

    private String pattern;

    private Object[] args;

    private final StringBuilder buffer = new StringBuilder(2048);

    private final MessagePatternAnalysis analysis = new MessagePatternAnalysis();

    private final MessagePatternAnalysis preanalyzed = new MessagePatternAnalysis();

    @Setup
    public void setUp() {
        final char[] literal = new char[literalLength];
        Arrays.fill(literal, 'x');
        final StringBuilder patternBuilder = new StringBuilder();
        for (int i = 0; i < placeholderCount; i++) {
            if (escaped) {
                patternBuilder.append("\\{}");
            }
            patternBuilder.append(literal).append("{}");
        }
        // Keeps the pattern nonempty when there are no placeholders
        patternBuilder.append(literal);
        pattern = patternBuilder.toString();
        args = new Object[placeholderCount];
        Arrays.fill(args, "arg");
        ParameterFormatter.analyzePattern(pattern, placeholderCount, preanalyzed);
    }

    @Benchmark
    public int analyze() {
        ParameterFormatter.analyzePattern(pattern, placeholderCount, analysis);
        return analysis.placeholderCount;
    }

    @Benchmark
    public int analyzeAndFormat() {
        ParameterFormatter.analyzePattern(pattern, placeholderCount, analysis);
        return format(analysis);
    }

    @Benchmark
    public int formatPreanalyzed() {
        return format(preanalyzed);
    }

    private int format(final MessagePatternAnalysis patternAnalysis) {
        buffer.setLength(0);
        ParameterFormatter.formatMessage(buffer, pattern, args, placeholderCount, patternAnalysis);
        return buffer.length();
    }
}
