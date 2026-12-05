package com.chemical.core.sandbox;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal strict JSON reader used by {@link PatternJson}.
 *
 * <p>The sandbox package is intentionally dependency-free (no Minecraft, no
 * Gson) so its tests and future headless uses can run with plain Java. This
 * parser implements the RFC 8259 value subset needed for pattern files and
 * rejects trailing commas, comments, duplicate object keys, non-finite numbers
 * and trailing content with a position in the message. It is not a general
 * purpose JSON library.</p>
 */
final class SandboxJson
{
    private SandboxJson()
    {
    }

    static Object parse(String text)
    {
        if (text == null) throw new SandboxException("json text must not be null");
        return new Parser(text).parse();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> object(Object value, String where)
    {
        if (!(value instanceof Map<?, ?> map))
            throw new SandboxException(where + " must be a JSON object");
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    static List<Object> array(Object value, String where)
    {
        if (!(value instanceof List<?> list))
            throw new SandboxException(where + " must be a JSON array");
        return (List<Object>) list;
    }

    static String string(Object value, String where)
    {
        if (!(value instanceof String text))
            throw new SandboxException(where + " must be a JSON string");
        return text;
    }

    static Double number(Object value, String where)
    {
        if (!(value instanceof Double number))
            throw new SandboxException(where + " must be a JSON number");
        return number;
    }

    static int integer(Object value, String where)
    {
        double number = number(value, where);
        int integer = (int) number;
        if (integer != number)
            throw new SandboxException(where + " must be an integer, got " + number);
        return integer;
    }

    private static final class Parser
    {
        private final String text;
        private int position;

        private Parser(String text)
        {
            this.text = text;
        }

        private Object parse()
        {
            skipWhitespace();
            Object value = parseValue();
            skipWhitespace();
            if (position != text.length())
                throw error("unexpected trailing characters");
            return value;
        }

        private Object parseValue()
        {
            if (position >= text.length()) throw error("unexpected end of input");
            char current = text.charAt(position);
            return switch (current)
            {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> parseNumber();
            };
        }

        private Map<String, Object> parseObject()
        {
            expect('{');
            skipWhitespace();
            Map<String, Object> object = new LinkedHashMap<>();
            if (peek('}'))
            {
                position++;
                return object;
            }
            while (true)
            {
                skipWhitespace();
                if (!peek('"')) throw error("object key must be a string");
                String key = parseString();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                Object value = parseValue();
                if (object.containsKey(key))
                    throw error("duplicate object key '" + key + "'");
                object.put(key, value);
                skipWhitespace();
                if (peek(','))
                {
                    position++;
                    continue;
                }
                if (peek('}'))
                {
                    position++;
                    return object;
                }
                throw error("expected ',' or '}' in object");
            }
        }

        private List<Object> parseArray()
        {
            expect('[');
            skipWhitespace();
            List<Object> array = new ArrayList<>();
            if (peek(']'))
            {
                position++;
                return array;
            }
            while (true)
            {
                skipWhitespace();
                array.add(parseValue());
                skipWhitespace();
                if (peek(','))
                {
                    position++;
                    continue;
                }
                if (peek(']'))
                {
                    position++;
                    return array;
                }
                throw error("expected ',' or ']' in array");
            }
        }

        private String parseString()
        {
            expect('"');
            StringBuilder value = new StringBuilder();
            while (position < text.length())
            {
                char current = text.charAt(position++);
                if (current == '"') return value.toString();
                if (current == '\\')
                {
                    if (position >= text.length()) throw error("unterminated string escape");
                    char escape = text.charAt(position++);
                    switch (escape)
                    {
                        case '"' -> value.append('"');
                        case '\\' -> value.append('\\');
                        case '/' -> value.append('/');
                        case 'b' -> value.append('\b');
                        case 'f' -> value.append('\f');
                        case 'n' -> value.append('\n');
                        case 'r' -> value.append('\r');
                        case 't' -> value.append('\t');
                        case 'u' -> value.append(parseUnicodeEscape());
                        default -> throw error("invalid string escape '\\" + escape + "'");
                    }
                    continue;
                }
                if (current < 0x20) throw error("unescaped control character in string");
                value.append(current);
            }
            throw error("unterminated string");
        }

        private char parseUnicodeEscape()
        {
            if (position + 4 > text.length()) throw error("truncated unicode escape");
            int value = 0;
            for (int i = 0; i < 4; i++)
            {
                char digit = text.charAt(position++);
                int hex = Character.digit(digit, 16);
                if (hex < 0) throw error("invalid unicode escape digit '" + digit + "'");
                value = (value << 4) | hex;
            }
            return (char) value;
        }

        private double parseNumber()
        {
            int start = position;
            if (peek('-')) position++;
            if (position >= text.length()) throw error("truncated number");
            char first = text.charAt(position);
            if (first == '0')
            {
                position++;
                if (position < text.length() && Character.isDigit(text.charAt(position)))
                    throw error("leading zeros are not allowed");
            }
            else if (first >= '1' && first <= '9')
            {
                position++;
                while (position < text.length() && Character.isDigit(text.charAt(position))) position++;
            }
            else
            {
                throw error("unexpected character '" + first + "' where a value was expected");
            }
            if (peek('.'))
            {
                position++;
                int digitsStart = position;
                while (position < text.length() && Character.isDigit(text.charAt(position))) position++;
                if (position == digitsStart) throw error("fraction requires at least one digit");
            }
            if (peek('e') || peek('E'))
            {
                position++;
                if (peek('+') || peek('-')) position++;
                int digitsStart = position;
                while (position < text.length() && Character.isDigit(text.charAt(position))) position++;
                if (position == digitsStart) throw error("exponent requires at least one digit");
            }
            String token = text.substring(start, position);
            double value;
            try
            {
                value = Double.parseDouble(token);
            }
            catch (NumberFormatException exception)
            {
                throw error("invalid number '" + token + "'");
            }
            if (!Double.isFinite(value)) throw error("number must be finite: " + token);
            return value;
        }

        private Object parseLiteral(String expected, Object value)
        {
            if (!text.startsWith(expected, position))
                throw error("unexpected literal near position " + position);
            position += expected.length();
            return value;
        }

        private void expect(char expected)
        {
            if (position >= text.length() || text.charAt(position) != expected)
                throw error("expected '" + expected + "'");
            position++;
        }

        private boolean peek(char expected)
        {
            return position < text.length() && text.charAt(position) == expected;
        }

        private void skipWhitespace()
        {
            while (position < text.length())
            {
                char current = text.charAt(position);
                if (current != ' ' && current != '\t' && current != '\n' && current != '\r') return;
                position++;
            }
        }

        private SandboxException error(String message)
        {
            return new SandboxException("pattern json at position " + position + ": " + message);
        }
    }
}
