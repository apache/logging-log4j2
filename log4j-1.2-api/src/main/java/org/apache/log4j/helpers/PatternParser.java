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
package org.apache.log4j.helpers;

import java.text.DateFormat;
import java.text.DateFormatSymbols;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import org.apache.log4j.Layout;
import org.apache.log4j.spi.LocationInfo;
import org.apache.log4j.spi.LoggingEvent;
import org.apache.logging.log4j.core.pattern.DatePatternConverter;

// Contributors:   Nelson Minar <(nelson@monkey.org>
//                 Igor E. Poteryaev <jah@mail.ru>
//                 Reinhard Deschler <reinhard.deschler@web.de>

/**
 * Most of the work of the {@link org.apache.log4j.PatternLayout} class is delegated to the PatternParser class.
 *
 * <p>
 * It is this class that parses conversion patterns and creates a chained list of {@link OptionConverter
 * OptionConverters}.
 *
 * @author <a href=mailto:"cakalijp@Maritz.com">James P. Cakalic</a>
 * @author Ceki G&uuml;lc&uuml;
 * @author Anders Kristensen
 *
 * @since 0.8.2
 */
public class PatternParser {

    private static final char ESCAPE_CHAR = '%';

    private static final int LITERAL_STATE = 0;
    private static final int CONVERTER_STATE = 1;
    private static final int DOT_STATE = 3;
    private static final int MIN_STATE = 4;
    private static final int MAX_STATE = 5;

    static final int FULL_LOCATION_CONVERTER = 1000;
    static final int METHOD_LOCATION_CONVERTER = 1001;
    static final int CLASS_LOCATION_CONVERTER = 1002;
    static final int LINE_LOCATION_CONVERTER = 1003;
    static final int FILE_LOCATION_CONVERTER = 1004;

    static final int RELATIVE_TIME_CONVERTER = 2000;
    static final int THREAD_CONVERTER = 2001;
    static final int LEVEL_CONVERTER = 2002;
    static final int NDC_CONVERTER = 2003;
    static final int MESSAGE_CONVERTER = 2004;

    int state;
    protected StringBuffer currentLiteral = new StringBuffer(32);
    protected int patternLength;
    protected int i;
    PatternConverter head;
    PatternConverter tail;
    protected FormattingInfo formattingInfo = new FormattingInfo();
    protected String pattern;

    public PatternParser(final String pattern) {
        this.pattern = pattern;
        patternLength = pattern.length();
        state = LITERAL_STATE;
    }

    private void addToList(PatternConverter pc) {
        if (head == null) {
            head = tail = pc;
        } else {
            tail.next = pc;
            tail = pc;
        }
    }

    protected String extractOption() {
        if ((i < patternLength) && (pattern.charAt(i) == '{')) {
            final int end = pattern.indexOf('}', i);
            if (end > i) {
                final String r = pattern.substring(i + 1, end);
                i = end + 1;
                return r;
            }
        }
        return null;
    }

    /**
     * The option is expected to be in decimal and positive. In case of error, zero is returned.
     */
    protected int extractPrecisionOption() {
        final String opt = extractOption();
        int r = 0;
        if (opt != null) {
            try {
                r = Integer.parseInt(opt);
                if (r <= 0) {
                    LogLog.error("Precision option (" + opt + ") isn't a positive integer.");
                    r = 0;
                }
            } catch (NumberFormatException e) {
                LogLog.error("Category option \"" + opt + "\" not a decimal integer.", e);
            }
        }
        return r;
    }

    public PatternConverter parse() {
        char c;
        i = 0;
        while (i < patternLength) {
            c = pattern.charAt(i++);
            switch (state) {
                case LITERAL_STATE:
                    // In literal state, the last char is always a literal.
                    if (i == patternLength) {
                        currentLiteral.append(c);
                        continue;
                    }
                    if (c == ESCAPE_CHAR) {
                        // peek at the next char.
                        switch (pattern.charAt(i)) {
                            case ESCAPE_CHAR:
                                currentLiteral.append(c);
                                i++; // move pointer
                                break;
                            case 'n':
                                currentLiteral.append(Layout.LINE_SEP);
                                i++; // move pointer
                                break;
                            default:
                                if (currentLiteral.length() != 0) {
                                    addToList(new LiteralPatternConverter(currentLiteral.toString()));
                                    // LogLog.debug("Parsed LITERAL converter: \""
                                    // +currentLiteral+"\".");
                                }
                                currentLiteral.setLength(0);
                                currentLiteral.append(c); // append %
                                state = CONVERTER_STATE;
                                formattingInfo.reset();
                        }
                    } else {
                        currentLiteral.append(c);
                    }
                    break;
                case CONVERTER_STATE:
                    currentLiteral.append(c);
                    switch (c) {
                        case '-':
                            formattingInfo.leftAlign = true;
                            break;
                        case '.':
                            state = DOT_STATE;
                            break;
                        default:
                            if (c >= '0' && c <= '9') {
                                formattingInfo.min = c - '0';
                                state = MIN_STATE;
                            } else finalizeConverter(c);
                    } // switch
                    break;
                case MIN_STATE:
                    currentLiteral.append(c);
                    if (c >= '0' && c <= '9') formattingInfo.min = formattingInfo.min * 10 + (c - '0');
                    else if (c == '.') state = DOT_STATE;
                    else {
                        finalizeConverter(c);
                    }
                    break;
                case DOT_STATE:
                    currentLiteral.append(c);
                    if (c >= '0' && c <= '9') {
                        formattingInfo.max = c - '0';
                        state = MAX_STATE;
                    } else {
                        LogLog.error("Error occurred in position " + i + ".\n Was expecting digit, instead got char \""
                                + c + "\".");
                        state = LITERAL_STATE;
                    }
                    break;
                case MAX_STATE:
                    currentLiteral.append(c);
                    if (c >= '0' && c <= '9') formattingInfo.max = formattingInfo.max * 10 + (c - '0');
                    else {
                        finalizeConverter(c);
                        state = LITERAL_STATE;
                    }
                    break;
            } // switch
        } // while
        if (currentLiteral.length() != 0) {
            addToList(new LiteralPatternConverter(currentLiteral.toString()));
            // LogLog.debug("Parsed LITERAL converter: \""+currentLiteral+"\".");
        }
        return head;
    }

    protected void finalizeConverter(char c) {
        PatternConverter pc = null;
        switch (c) {
            case 'c':
                pc = new CategoryPatternConverter(formattingInfo, extractPrecisionOption());
                // LogLog.debug("CATEGORY converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'C':
                pc = new ClassNamePatternConverter(formattingInfo, extractPrecisionOption());
                // LogLog.debug("CLASS_NAME converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'd':
                final String dOpt = extractOption();
                pc = createDatePatternConverter(
                        formattingInfo, dOpt == null ? AbsoluteTimeDateFormat.ISO8601_DATE_FORMAT : dOpt);
                // LogLog.debug("DATE converter {"+dateFormatStr+"}.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'F':
                pc = new LocationPatternConverter(formattingInfo, FILE_LOCATION_CONVERTER);
                // LogLog.debug("File name converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'l':
                pc = new LocationPatternConverter(formattingInfo, FULL_LOCATION_CONVERTER);
                // LogLog.debug("Location converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'L':
                pc = new LocationPatternConverter(formattingInfo, LINE_LOCATION_CONVERTER);
                // LogLog.debug("LINE NUMBER converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'm':
                pc = new BasicPatternConverter(formattingInfo, MESSAGE_CONVERTER);
                // LogLog.debug("MESSAGE converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'M':
                pc = new LocationPatternConverter(formattingInfo, METHOD_LOCATION_CONVERTER);
                // LogLog.debug("METHOD converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'p':
                pc = new BasicPatternConverter(formattingInfo, LEVEL_CONVERTER);
                // LogLog.debug("LEVEL converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 'r':
                pc = new BasicPatternConverter(formattingInfo, RELATIVE_TIME_CONVERTER);
                // LogLog.debug("RELATIVE time converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            case 't':
                pc = new BasicPatternConverter(formattingInfo, THREAD_CONVERTER);
                // LogLog.debug("THREAD converter.");
                // formattingInfo.dump();
                currentLiteral.setLength(0);
                break;
            /*
             * case 'u': if(i < patternLength) { char cNext = pattern.charAt(i); if(cNext >= '0' && cNext <= '9') { pc = new
             * UserFieldPatternConverter(formattingInfo, cNext - '0'); LogLog.debug("USER converter ["+cNext+"].");
             * formattingInfo.dump(); currentLiteral.setLength(0); i++; } else LogLog.error("Unexpected char"
             * +cNext+" at position "+i); } break;
             */
            case 'x':
                pc = new BasicPatternConverter(formattingInfo, NDC_CONVERTER);
                // LogLog.debug("NDC converter.");
                currentLiteral.setLength(0);
                break;
            case 'X':
                final String xOpt = extractOption();
                pc = new MDCPatternConverter(formattingInfo, xOpt);
                currentLiteral.setLength(0);
                break;
            default:
                LogLog.error("Unexpected char [" + c + "] at position " + i + " in conversion pattern.");
                pc = new LiteralPatternConverter(currentLiteral.toString());
                currentLiteral.setLength(0);
        }

        addConverter(pc);
    }

    protected void addConverter(PatternConverter pc) {
        currentLiteral.setLength(0);
        // Add the pattern converter to the list.
        addToList(pc);
        // Next pattern is assumed to be a literal.
        state = LITERAL_STATE;
        // Reset formatting info
        formattingInfo.reset();
    }

    // ---------------------------------------------------------------------
    // PatternConverters
    // ---------------------------------------------------------------------

    private static class BasicPatternConverter extends PatternConverter {
        int type;

        BasicPatternConverter(final FormattingInfo formattingInfo, final int type) {
            super(formattingInfo);
            this.type = type;
        }

        public String convert(final LoggingEvent event) {
            switch (type) {
                case RELATIVE_TIME_CONVERTER:
                    return (Long.toString(event.timeStamp - LoggingEvent.getStartTime()));
                case THREAD_CONVERTER:
                    return event.getThreadName();
                case LEVEL_CONVERTER:
                    return event.getLevel().toString();
                case NDC_CONVERTER:
                    return event.getNDC();
                case MESSAGE_CONVERTER: {
                    return event.getRenderedMessage();
                }
                default:
                    return null;
            }
        }
    }

    private static class LiteralPatternConverter extends PatternConverter {
        private String literal;

        LiteralPatternConverter(final String value) {
            literal = value;
        }

        public final void format(final StringBuffer sbuf, final LoggingEvent event) {
            sbuf.append(literal);
        }

        public String convert(final LoggingEvent event) {
            return literal;
        }
    }

    private static PatternConverter createDatePatternConverter(
            final FormattingInfo formattingInfo, final String dateFormatStr) {
        DateFormat df;
        final String corePattern;
        if (dateFormatStr.equalsIgnoreCase(AbsoluteTimeDateFormat.ISO8601_DATE_FORMAT)) {
            df = new ISO8601DateFormat();
            corePattern = "yyyy-MM-dd HH:mm:ss,SSS";
        } else if (dateFormatStr.equalsIgnoreCase(AbsoluteTimeDateFormat.ABS_TIME_DATE_FORMAT)) {
            df = new AbsoluteTimeDateFormat();
            corePattern = "HH:mm:ss,SSS";
        } else if (dateFormatStr.equalsIgnoreCase(AbsoluteTimeDateFormat.DATE_AND_TIME_DATE_FORMAT)) {
            df = new DateTimeDateFormat();
            corePattern = "dd MMM yyyy HH:mm:ss,SSS";
        } else {
            // Custom patterns use SimpleDateFormat semantics, which differ from DateTimeFormatter.
            try {
                df = new SimpleDateFormat(dateFormatStr);
            } catch (IllegalArgumentException e) {
                LogLog.error("Could not instantiate SimpleDateFormat with " + dateFormatStr, e);
                df = (DateFormat) OptionConverter.instantiateByClassName(
                        "org.apache.log4j.helpers.ISO8601DateFormat", DateFormat.class, null);
            }
            corePattern = null;
        }
        if (corePattern != null && isCoreDatePatternConverterAvailable()) {
            return CoreDatePatternConverter.create(formattingInfo, df, corePattern);
        }
        return new LegacyDatePatternConverter(formattingInfo, df);
    }

    private static boolean isCoreDatePatternConverterAvailable() {
        try {
            Class.forName("org.apache.logging.log4j.core.pattern.DatePatternConverter");
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    private static class LegacyDatePatternConverter extends PatternConverter {
        private final DateFormat df;
        private final Date date = new Date();

        LegacyDatePatternConverter(final FormattingInfo formattingInfo, final DateFormat df) {
            super(formattingInfo);
            this.df = df;
        }

        public String convert(final LoggingEvent event) {
            date.setTime(event.timeStamp);
            String converted = null;
            try {
                converted = df.format(date);
            } catch (Exception ex) {
                LogLog.error("Error occurred while converting date.", ex);
            }
            return converted;
        }
    }

    // Keep references to optional Core types in this class, which is only loaded when Core is present.
    private static final class CoreDatePatternConverter extends LegacyDatePatternConverter {
        private final DatePatternConverter converter;
        private final TimeZone timeZone;
        private final long minTimestamp;
        private final long maxTimestamp;

        private CoreDatePatternConverter(
                final FormattingInfo formattingInfo, final DateFormat df, final String pattern, final Locale locale) {
            super(formattingInfo, df);
            timeZone = df.getTimeZone();
            converter =
                    DatePatternConverter.newInstance(new String[] {pattern, timeZone.getID(), locale.toLanguageTag()});
            final ZoneId zone = timeZone.toZoneId();
            // Legacy TimeZone has no offset changes before 1900.
            minTimestamp =
                    LocalDate.of(1900, 1, 2).atStartOfDay(zone).toInstant().toEpochMilli();
            // The legacy calendar formats years without the sign used by DateTimeFormatter.
            maxTimestamp =
                    LocalDate.of(10000, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli();
        }

        static PatternConverter create(final FormattingInfo formattingInfo, final DateFormat df, final String pattern) {
            final Locale locale = Locale.getDefault(Locale.Category.FORMAT);
            final TimeZone timeZone = df.getTimeZone();
            if (!"gregory".equals(df.getCalendar().getCalendarType())
                    || !timeZone.hasSameRules(TimeZone.getTimeZone(timeZone.getID()))
                    || !locale.equals(Locale.forLanguageTag(locale.toLanguageTag()))
                    || (df instanceof DateTimeDateFormat && !hasSameShortMonths(locale))) {
                return new LegacyDatePatternConverter(formattingInfo, df);
            }
            return new CoreDatePatternConverter(formattingInfo, df, pattern, locale);
        }

        private static boolean hasSameShortMonths(final Locale locale) {
            final String[] legacyMonths = DateFormatSymbols.getInstance(locale).getShortMonths();
            final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MMM", locale);
            for (int month = 1; month <= 12; month++) {
                if (!legacyMonths[month - 1].equals(formatter.format(LocalDate.of(2000, month, 1)))) {
                    return false;
                }
            }
            return true;
        }

        @Override
        @SuppressWarnings("deprecation") // The Log4j 1 LoggingEvent exposes epoch milliseconds.
        public String convert(final LoggingEvent event) {
            if (event.timeStamp < minTimestamp
                    || event.timeStamp >= maxTimestamp
                    // Core ignores the seconds of an offset, which some zones used until 1972.
                    || timeZone.getOffset(event.timeStamp) % 60_000 != 0) {
                return super.convert(event);
            }
            final StringBuilder output = new StringBuilder();
            converter.format(event.timeStamp, output);
            return output.toString();
        }
    }

    private static class MDCPatternConverter extends PatternConverter {
        private String key;

        MDCPatternConverter(final FormattingInfo formattingInfo, final String key) {
            super(formattingInfo);
            this.key = key;
        }

        public String convert(final LoggingEvent event) {
            if (key == null) {
                final StringBuffer buf = new StringBuffer("{");
                final Map properties = event.getProperties();
                if (properties.size() > 0) {
                    final Object[] keys = properties.keySet().toArray();
                    Arrays.sort(keys);
                    for (int i = 0; i < keys.length; i++) {
                        buf.append('{');
                        buf.append(keys[i]);
                        buf.append(',');
                        buf.append(properties.get(keys[i]));
                        buf.append('}');
                    }
                }
                buf.append('}');
                return buf.toString();
            } else {
                final Object val = event.getMDC(key);
                if (val == null) {
                    return null;
                } else {
                    return val.toString();
                }
            }
        }
    }

    private class LocationPatternConverter extends PatternConverter {
        int type;

        LocationPatternConverter(final FormattingInfo formattingInfo, final int type) {
            super(formattingInfo);
            this.type = type;
        }

        public String convert(final LoggingEvent event) {
            final LocationInfo locationInfo = event.getLocationInformation();
            switch (type) {
                case FULL_LOCATION_CONVERTER:
                    return locationInfo.fullInfo;
                case METHOD_LOCATION_CONVERTER:
                    return locationInfo.getMethodName();
                case LINE_LOCATION_CONVERTER:
                    return locationInfo.getLineNumber();
                case FILE_LOCATION_CONVERTER:
                    return locationInfo.getFileName();
                default:
                    return null;
            }
        }
    }

    private abstract static class NamedPatternConverter extends PatternConverter {
        int precision;

        NamedPatternConverter(final FormattingInfo formattingInfo, final int precision) {
            super(formattingInfo);
            this.precision = precision;
        }

        abstract String getFullyQualifiedName(LoggingEvent event);

        public String convert(final LoggingEvent event) {
            final String n = getFullyQualifiedName(event);
            if (precision <= 0) return n;
            else {
                final int len = n.length();

                // We substract 1 from 'len' when assigning to 'end' to avoid out of
                // bounds exception in return r.substring(end+1, len). This can happen if
                // precision is 1 and the category name ends with a dot.
                int end = len - 1;
                for (int i = precision; i > 0; i--) {
                    end = n.lastIndexOf('.', end - 1);
                    if (end == -1) return n;
                }
                return n.substring(end + 1, len);
            }
        }
    }

    private class ClassNamePatternConverter extends NamedPatternConverter {

        ClassNamePatternConverter(final FormattingInfo formattingInfo, final int precision) {
            super(formattingInfo, precision);
        }

        String getFullyQualifiedName(final LoggingEvent event) {
            return event.getLocationInformation().getClassName();
        }
    }

    private class CategoryPatternConverter extends NamedPatternConverter {

        CategoryPatternConverter(final FormattingInfo formattingInfo, final int precision) {
            super(formattingInfo, precision);
        }

        String getFullyQualifiedName(final LoggingEvent event) {
            return event.getLoggerName();
        }
    }
}
