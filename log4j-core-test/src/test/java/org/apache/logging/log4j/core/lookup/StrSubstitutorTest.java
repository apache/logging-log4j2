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
package org.apache.logging.log4j.core.lookup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import org.apache.logging.log4j.ThreadContext;
import org.apache.logging.log4j.core.LogEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class StrSubstitutorTest {

    private static final String TESTKEY = "TestKey";
    private static final String TESTVAL = "TestValue";

    @AfterAll
    static void after() {
        System.clearProperty(TESTKEY);
    }

    @BeforeAll
    static void before() {
        System.setProperty(TESTKEY, TESTVAL);
    }

    @Test
    void testJavaDocExample() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("animal", "quick brown fox");
        valuesMap.put("target", "lazy dog");
        final String templateString = "The ${animal} jumped over the ${target}.";
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        final String resolvedString = sub.replace(templateString);
        assertEquals("The quick brown fox jumped over the lazy dog.", resolvedString);
    }

    @Test
    void testDelimiterExampleFromJavaDoc() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("animal", "quick brown fox");
        valuesMap.put("target", "lazy dog");
        final String templateString = "The ${animal} jumped over the ${target}. ${undefined.number:-1234567890}";
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        final String resolvedString = sub.replace(templateString);
        assertEquals("The quick brown fox jumped over the lazy dog. 1234567890", resolvedString);
    }

    @Test
    void testEscapedRecursionExampleFromJavaDoc() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("name", "x");
        final String templateString = "The variable $${${name}} must be used.";
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);

        sub.setEnableSubstitutionInVariables(false);
        final String resolvedString = sub.replace(templateString);
        assertEquals("The variable ${x} must be used.", resolvedString);

        // Due to escaping enabling recursion now should make no difference.
        sub.setEnableSubstitutionInVariables(true);
        final String resolvedStringWithRecursion = sub.replace(templateString);
        assertEquals(resolvedString, resolvedStringWithRecursion);
    }

    @Test
    void testPrePostfixRecursionExampleFromJavaDoc() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("name", "x");
        final String templateString = "The variable ${$[name]} must be used.";
        final StrSubstitutor sub = new StrSubstitutor(valuesMap, "$[", "]");
        final String resolvedString = sub.replace(templateString);
        assertEquals("The variable ${x} must be used.", resolvedString);
    }

    @Test
    void testRecursionExampleFromJavaDoc() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("name", "x");
        valuesMap.put("x", "3");
        final String templateString = "The value ${${name}} must be used.";
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);

        sub.setEnableSubstitutionInVariables(false);
        assertEquals("The value ${${name}} must be used.", sub.replace(templateString));

        sub.setEnableSubstitutionInVariables(true);
        assertEquals("The value 3 must be used.", sub.replace(templateString));
    }

    @Test
    void testValueEscapeDelimiter() {
        final Map<String, String> valuesMap = new HashMap<>();
        // Example from MainMapLookup. Key contains ":-"
        valuesMap.put("main:--file", "path/file.txt");
        // Create substitutor, initially without support for escaping :-
        final StrSubstitutor sub = new StrSubstitutor(
                new RecursiveLookup(valuesMap),
                StrSubstitutor.DEFAULT_PREFIX,
                StrSubstitutor.DEFAULT_SUFFIX,
                StrSubstitutor.DEFAULT_ESCAPE,
                StrSubstitutor.DEFAULT_VALUE_DELIMITER,
                null // Ensure valueEscapeMatcher == null
                );
        // regular default values work without a valueEscapeMatcher.
        assertEquals("3", sub.replace("${y:-3}"));
        // variables with ':-' are treated as if they have a default value
        assertEquals("-file", sub.replace("${main:--file}"));
        // yet escaping doesn't work anymore (results in the original string).
        assertEquals("${main:\\--file}", sub.replace("${main:\\--file}"));

        // ensure there is valueEscapeMatcher (by resetting the value delimiter)
        sub.setValueDelimiter(StrSubstitutor.DEFAULT_VALUE_DELIMITER_STRING);
        // now the escaped variable with ":-" in it will be resolved.
        assertEquals("path/file.txt", sub.replace("${main:\\--file}"));
        // default values continue to work:
        assertEquals("no help", sub.replace("${main:\\--help:-no help}"));
        // even in minimalistic corner case:
        assertEquals("", sub.replace("${:\\-:-}"));
    }

    @Test
    void testEscapedClosingBraceInDefaultValue() {
        final Map<String, String> valuesMap = new HashMap<>();
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("%d{yyyy-MM-dd HH:mm:ss}{GMT+00}", sub.replace("${undefined:-%d{yyyy-MM-dd HH:mm:ss$}{GMT+00$}}"));
        assertEquals("}", sub.replace("${undefined:-$}}"));
        final StrSubstitutor interpolating = new StrSubstitutor(new Interpolator(new PropertiesLookup(valuesMap)));
        assertEquals(
                "%d{yyyy-MM-dd HH:mm:ss}{GMT+00}",
                interpolating.replace("${env:LOG4J_UNDEFINED_TZ:-%d{yyyy-MM-dd HH:mm:ss$}{GMT+00$}}"));
    }

    @Test
    void testEscapedDelimiterInDefaultValue() {
        final StrSubstitutor sub = new StrSubstitutor(new HashMap<>());
        assertEquals("a:-b", sub.replace("${undefined:-a$:-b}"));
        assertEquals("a:-b", sub.replace("${undefined:-a:$-b}"));
    }

    @Test
    void testEscapedEscapeCharacter() {
        final StrSubstitutor sub = new StrSubstitutor(new HashMap<>());
        assertEquals("$", sub.replace("${undefined:-$$}"));
        assertEquals("cost $5", sub.replace("${undefined:-cost $$5}"));
    }

    @Test
    void testEscapedDelimiterInVariableName() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("name:-x", "value");
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("value", sub.replace("${name$:-x}"));
        assertEquals("value", sub.replace("${name:$-x}"));
        final String property = "-" + TESTKEY;
        System.setProperty(property, TESTVAL);
        try {
            final StrSubstitutor interpolating = new StrSubstitutor(new Interpolator(new PropertiesLookup(valuesMap)));
            assertEquals(TESTVAL, interpolating.replace("${sys$:-" + TESTKEY + "}"));
            assertEquals(TESTVAL, interpolating.replace("${sys:$-" + TESTKEY + "}"));
        } finally {
            System.clearProperty(property);
        }
    }

    @Test
    void testNestedLookupsWithEscapedCharacters() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("animal", "quick brown fox");
        valuesMap.put("name", "animal");
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("quick brown fox", sub.replace("${undefined:-${animal}}"));
        assertEquals("quick brown fox", sub.replace("${${name}}"));
        assertEquals("quick brown fox }", sub.replace("${undefined:-${animal} $}}"));
        assertEquals("quick brown fox:-}", sub.replace("${undefined:-${${name}}$:-$}}"));
        assertEquals("a}b", sub.replace("${undefined:-${undefined2:-a$}b}}"));
    }

    @Test
    void testEscapedVariableInDefaultValue() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("x", "set");
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("set", sub.replace("${x:-$${k}}"));
        assertEquals("${k}", sub.replace("${undefined:-$${k}}"));
    }

    @Test
    void testValuesOfNestedVariablesAreNotUnescaped() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("dollars", "a$$b");
        valuesMap.put("brace", "a$}b");
        valuesMap.put("dollar", "$");
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("a$$b", sub.replace("${undefined:-${dollars}}"));
        assertEquals("a$}b", sub.replace("${undefined:-${brace}}"));
        assertEquals("$-x", sub.replace("${undefined:-${dollar}-x}"));
    }

    @Test
    void testValueEndingWithEscapeCharacterEscapesFollowingVariable() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("dollar", "$");
        valuesMap.put("animal", "fox");
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("${animal}", sub.replace("${dollar}${animal}"));
        assertEquals("${animal}", sub.replace("${undefined:-${dollar}${animal}}"));
    }

    @Test
    void testEscapeCharacterBeforeOtherCharactersIsLiteral() {
        final Map<String, String> valuesMap = new HashMap<>();
        valuesMap.put("animal", "quick brown fox");
        final StrSubstitutor sub = new StrSubstitutor(valuesMap);
        assertEquals("$x", sub.replace("${undefined:-$x}"));
        assertEquals("a$b c$ d", sub.replace("${undefined:-a$b c$ d}"));
        assertEquals("$$ quick brown fox", sub.replace("$$ ${animal}"));
        assertEquals("a$:b c$-d e$}f", sub.replace("a$:b c$-d e$}f"));
        assertEquals("${animal}", sub.replace("$${animal}"));
    }

    @Test
    void testEscapedCharactersAfterEscapedValueDelimiter() {
        final String nameWithColon = "-a:b";
        final String nameWithDelimiter = "-a:-b";
        System.setProperty(nameWithColon, "colon");
        System.setProperty(nameWithDelimiter, "delimiter");
        try {
            final StrSubstitutor sub = new StrSubstitutor(new Interpolator(new PropertiesLookup(new HashMap<>())));
            assertEquals("colon", sub.replace("${sys:\\-a$:b}"));
            assertEquals("delimiter", sub.replace("${sys:\\-a$:-b}"));
            assertEquals("a}b", sub.replace("${sys:\\-log4j.undef:-a$}b}"));
        } finally {
            System.clearProperty(nameWithColon);
            System.clearProperty(nameWithDelimiter);
        }
    }

    @Test
    void testEscapedClosingBraceWithoutValueEscapeDelimiter() {
        final StrSubstitutor sub = new StrSubstitutor(
                new MapLookup(new HashMap<>()),
                StrMatcher.stringMatcher("${"),
                StrMatcher.charMatcher('}'),
                '$',
                StrMatcher.stringMatcher(":-"),
                null);
        assertEquals("a}b", sub.replace("${undefined:-a$}b}"));
    }

    @Test
    void testEscapedClosingBraceWithoutSubstitutionInVariables() {
        final StrSubstitutor sub = new StrSubstitutor(new HashMap<>());
        sub.setEnableSubstitutionInVariables(false);
        assertEquals("a}b", sub.replace("${undefined:-a$}b}"));
    }

    @Test
    void testUnclosedVariableAfterResolvedVariable() {
        final Map<String, String> map = new HashMap<>();
        map.put("b", "B");
        final StrSubstitutor sub = new StrSubstitutor(map);
        assertEquals("B ${abc", sub.replace("${b} ${abc"));
    }

    @Test
    void testDefault() {
        final Map<String, String> map = new HashMap<>();
        map.put(TESTKEY, TESTVAL);
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        ThreadContext.put(TESTKEY, TESTVAL);
        // String value = subst.replace("${sys:TestKey1:-${ctx:TestKey}}");
        final String value = subst.replace("${sys:TestKey1:-${ctx:TestKey}}");
        assertEquals("TestValue", value);
    }

    @Test
    void testDefaultReferencesLookupValue() {
        final Map<String, String> map = new HashMap<>();
        map.put(TESTKEY, "${java:version}");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        final String value = subst.replace("${sys:TestKey1:-${ctx:TestKey}}");
        assertEquals("${java:version}", value);
    }

    @Test
    void testInfiniteSubstitutionOnString() {
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(new HashMap<>()));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        final String infiniteSubstitution = "${${::-${::-$${::-j}}}}";
        assertEquals("j}", subst.replace(infiniteSubstitution));
    }

    @Test
    void testInfiniteSubstitutionOnStringBuilder() {
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(new HashMap<>()));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        final String infiniteSubstitution = "${${::-${::-$${::-j}}}}";
        assertEquals("j}", subst.replace(null, new StringBuilder(infiniteSubstitution)));
    }

    @Test
    void testLookup() {
        final Map<String, String> map = new HashMap<>();
        map.put(TESTKEY, TESTVAL);
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        ThreadContext.put(TESTKEY, TESTVAL);
        String value = subst.replace("${TestKey}-${ctx:TestKey}-${sys:TestKey}");
        assertEquals("TestValue-TestValue-TestValue", value);
        value = subst.replace("${BadKey}");
        assertEquals("${BadKey}", value);

        value = subst.replace("${BadKey:-Unknown}-${ctx:BadKey:-Unknown}-${sys:BadKey:-Unknown}");
        assertEquals("Unknown-Unknown-Unknown", value);
        value = subst.replace("${BadKey:-Unknown}-${ctx:BadKey}-${sys:BadKey:-Unknown}");
        assertEquals("Unknown-${ctx:BadKey}-Unknown", value);
        value = subst.replace("${BadKey:-Unknown}-${ctx:BadKey:-}-${sys:BadKey:-Unknown}");
        assertEquals("Unknown--Unknown", value);
    }

    @Test
    void testLookupsNestedWithoutRecursiveEvaluation() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${java:version}");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${java:version}", subst.replace("${${lower:C}t${lower:X}:first}"));
    }

    @Test
    void testLookupThrows() {
        final StrSubstitutor subst = new StrSubstitutor(new Interpolator(new StrLookup() {

            @Override
            public String lookup(final LogEvent event, final String key) {
                return lookup(key);
            }

            @Override
            public String lookup(final String key) {
                if ("throw".equals(key)) {
                    throw new RuntimeException();
                }
                return "success";
            }
        }));
        assertEquals("success ${foo:throw} success", subst.replace("${foo:a} ${foo:throw} ${foo:c}"));
    }

    @Test
    void testNestedSelfReferenceWithRecursiveEvaluation() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${${ctx:first}}");
        final StrLookup lookup = new Interpolator(new RecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${${ctx:first}}", subst.replace("${ctx:first}"));
    }

    @Test
    void testNoRecursiveEvaluationWithDefault() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${java:version}");
        map.put("second", "${java:runtime}");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${java:version}", subst.replace("${ctx:first:-${ctx:second}}"));
    }

    @Test
    void testNoRecursiveEvaluationWithDepthOne() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${java:version}");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${java:version}", subst.replace("${ctx:first}"));
    }

    @Test
    void testRandomWithRecursiveDefault() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${env:RANDOM:-${ctx:first}}");
        final StrLookup lookup = new Interpolator(new RecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${ctx:first}", subst.replace("${ctx:first}"));
    }

    @Test
    void testRecursiveSubstitution() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${ctx:first}");
        map.put("second", "secondValue");
        final StrLookup lookup = new Interpolator(new RecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${ctx:first} and secondValue", subst.replace("${ctx:first} and ${ctx:second}"));
    }

    @Test
    void testRecursiveWithDefault() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${ctx:first:-default}");
        final StrLookup lookup = new Interpolator(new RecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("default", subst.replace("${ctx:first}"));
    }

    @Test
    void testRecursiveWithRecursiveDefault() {
        final Map<String, String> map = new HashMap<>();
        map.put("first", "${ctx:first:-${ctx:first}}");
        final StrLookup lookup = new Interpolator(new RecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("${ctx:first}", subst.replace("${ctx:first}"));
    }

    @Test
    void testReplaceProperties() {
        final Properties properties = new Properties();
        properties.put("a", "A");
        assertNull(StrSubstitutor.replace((String) null, properties));
        assertNull(StrSubstitutor.replace((String) null, (Properties) null));
        assertEquals("A", StrSubstitutor.replace("${a}", properties));
        assertEquals("${a}", StrSubstitutor.replace("${a}", (Properties) null));
    }

    @Test
    void testTopLevelLookupsWithoutRecursiveEvaluation() {
        final Map<String, String> map = new HashMap<>();
        map.put("key", "VaLuE");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("value", subst.replace("${lower:${ctx:key}}"));
    }

    @Test
    void testTopLevelLookupsWithoutRecursiveEvaluation_doubleLower() {
        final Map<String, String> map = new HashMap<>();
        map.put("key", "VaLuE");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("value", subst.replace("${lower:${lower:${ctx:key}}}"));
    }

    @Test
    void testTopLevelLookupsWithoutRecursiveEvaluationAndDefaultValueLookup() {
        final Map<String, String> map = new HashMap<>();
        map.put("key2", "TWO");
        final StrLookup lookup = new Interpolator(new NonRecursiveLookup(map));
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        assertEquals("two", subst.replace("${lower:${ctx:key1:-${ctx:key2}}}"));
    }

    @Test
    void testNonRecursiveReferencesRecursive() {
        final StrLookup lookup = new StrLookup() {
            @Override
            public String lookup(final String key) {
                return "unexpected";
            }

            @Override
            public String lookup(final LogEvent event, final String key) {
                return "unexpected";
            }

            @Override
            public LookupResult evaluate(final String key) {
                return evaluate(null, key);
            }

            @Override
            public LookupResult evaluate(final LogEvent event, final String key) {
                switch (key) {
                    case "first":
                        return new RecursiveLookupResult("${second}");
                    case "second":
                        return new NonRecursiveLookupResult("${third}");
                    default:
                        return new RecursiveLookupResult("should not be used: " + key);
                }
            }
        };
        final StrSubstitutor subst = new StrSubstitutor(lookup);
        // First (recursive) expands to second, which is not recursive, so the literal '${third}' is used.
        assertEquals("${third}", subst.replace("${first}"));
    }

    private static final class RecursiveLookup extends AbstractLookup {

        private final Map<String, String> properties;

        RecursiveLookup(final Map<String, String> properties) {
            this.properties = properties;
        }

        @Override
        public String lookup(final LogEvent event, final String key) {
            final LookupResult result = evaluate(event, key);
            return result == null ? null : result.value();
        }

        @Override
        public LookupResult evaluate(final LogEvent event, final String key) {
            final String result = key == null ? null : properties.get(key);
            return result == null ? null : new RecursiveLookupResult(result);
        }
    }

    private static final class RecursiveLookupResult implements LookupResult {

        private final String value;

        RecursiveLookupResult(final String value) {
            this.value = value;
        }

        @Override
        public String value() {
            return value;
        }

        @Override
        public boolean isLookupEvaluationAllowedInValue() {
            return true;
        }
    }

    private static final class NonRecursiveLookup extends AbstractLookup {

        private final Map<String, String> properties;

        NonRecursiveLookup(final Map<String, String> properties) {
            this.properties = properties;
        }

        @Override
        public String lookup(final LogEvent event, final String key) {
            final LookupResult result = evaluate(event, key);
            return result == null ? null : result.value();
        }

        @Override
        public LookupResult evaluate(final LogEvent event, final String key) {
            final String result = key == null ? null : properties.get(key);
            return result == null ? null : new NonRecursiveLookupResult(result);
        }
    }

    private static final class NonRecursiveLookupResult implements LookupResult {

        private final String value;

        NonRecursiveLookupResult(final String value) {
            this.value = value;
        }

        @Override
        public String value() {
            return value;
        }

        @Override
        public boolean isLookupEvaluationAllowedInValue() {
            return false;
        }
    }
}
