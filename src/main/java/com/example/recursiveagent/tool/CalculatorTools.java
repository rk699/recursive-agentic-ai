package com.example.recursiveagent.tool;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class CalculatorTools {

    /**
     * Evaluates an arithmetic expression via a safe recursive-descent parser and returns a normalized numeric string.
     * Used instead of ScriptEngine or LLM mental math so calculations are exact and immune to code-injection attacks.
     */
    @Tool(name = "calculate",
            description = "Safely evaluate a mathematical expression. Supports +, -, *, /, %, ^, parentheses, constants (pi, e), and functions: sqrt, abs, round, floor, ceil, min, max, pow, log.")
    public String calculate(
            @ToolParam(description = "Arithmetic expression to evaluate, e.g. '(125 * 1.18) + sqrt(144)'")
            String expression) {
        if (expression == null || expression.isBlank()) {
            return "Error: expression must not be blank";
        }
        if (expression.length() > 500) {
            return "Error: expression too long (max 500 characters)";
        }
        try {
            Parser parser = new Parser(expression);
            double value = parser.parse();
            if (!Double.isFinite(value)) {
                return "Error: result is not finite (" + value + ")";
            }
            return formatNumber(value);
        } catch (IllegalArgumentException | ArithmeticException e) {
            return "Error: " + e.getMessage();
        }
    }

    /** Formats a finite double to up to 10 decimal places without trailing zeros or scientific notation for readable output. */
    private String formatNumber(double value) {
        if (value == 0.0) {
            return "0";
        }
        BigDecimal bd = BigDecimal.valueOf(value).setScale(10, RoundingMode.HALF_UP).stripTrailingZeros();
        return bd.toPlainString();
    }

    private static final class Parser {
        private final String input;
        private int pos = -1;
        private int ch;

        Parser(String input) {
            this.input = input;
            nextChar();
        }

        /** Entry point that parses the entire expression and rejects trailing unconsumed tokens. */
        double parse() {
            double result = parseExpression();
            skipWhitespace();
            if (ch != -1) {
                throw new IllegalArgumentException("Unexpected character '" + (char) ch + "' at position " + pos);
            }
            return result;
        }

        /** Advances the parser cursor by one character (or sets -1 at end of input). */
        private void nextChar() {
            ch = (++pos < input.length()) ? input.charAt(pos) : -1;
        }

        /** Skips consecutive whitespace characters so flexible expression formatting is supported. */
        private void skipWhitespace() {
            while (ch != -1 && Character.isWhitespace(ch)) {
                nextChar();
            }
        }

        /** Consumes the expected character if it matches after skipping whitespace; used by grammar rules. */
        private boolean eat(int expected) {
            skipWhitespace();
            if (ch == expected) {
                nextChar();
                return true;
            }
            return false;
        }

        /** Parses lowest-precedence binary addition (+) and subtraction (-) terms. */
        private double parseExpression() {
            double x = parseTerm();
            while (true) {
                if (eat('+')) {
                    x += parseTerm();
                } else if (eat('-')) {
                    x -= parseTerm();
                } else {
                    return x;
                }
            }
        }

        /** Parses multiplication (*), division (/), and modulo (%) with explicit divide-by-zero checks. */
        private double parseTerm() {
            double x = parseUnary();
            while (true) {
                if (eat('*')) {
                    x *= parseUnary();
                } else if (eat('/')) {
                    double divisor = parseUnary();
                    if (divisor == 0.0) {
                        throw new ArithmeticException("Division by zero");
                    }
                    x /= divisor;
                } else if (eat('%')) {
                    double divisor = parseUnary();
                    if (divisor == 0.0) {
                        throw new ArithmeticException("Modulo by zero");
                    }
                    x %= divisor;
                } else {
                    return x;
                }
            }
        }

        /** Parses unary plus/minus operators before exponentiation. */
        private double parseUnary() {
            if (eat('+')) {
                return parseUnary();
            }
            if (eat('-')) {
                return -parseUnary();
            }
            return parsePower();
        }

        /** Parses right-associative exponentiation (^), ensuring expressions like 2^3^2 evaluate as 2^(3^2). */
        private double parsePower() {
            double x = parsePrimary();
            if (eat('^')) {
                x = Math.pow(x, parseUnary());
            }
            return x;
        }

        /** Parses parenthesized sub-expressions, numeric literals, named constants (pi, e), and function calls. */
        private double parsePrimary() {
            skipWhitespace();
            if (eat('(')) {
                double x = parseExpression();
                if (!eat(')')) {
                    throw new IllegalArgumentException("Missing closing parenthesis");
                }
                return x;
            }
            if ((ch >= '0' && ch <= '9') || ch == '.') {
                return parseNumber();
            }
            if (Character.isLetter(ch)) {
                String ident = parseIdentifier();
                skipWhitespace();
                if (eat('(')) {
                    List<Double> args = parseArguments();
                    return applyFunction(ident, args);
                }
                return switch (ident) {
                    case "pi" -> Math.PI;
                    case "e" -> Math.E;
                    default -> throw new IllegalArgumentException("Unknown identifier: " + ident);
                };
            }
            throw new IllegalArgumentException("Unexpected token at position " + pos);
        }

        /** Reads decimal and scientific-notation numeric literals into a double value. */
        private double parseNumber() {
            int start = pos;
            while ((ch >= '0' && ch <= '9') || ch == '.') {
                nextChar();
            }
            if (ch == 'e' || ch == 'E') {
                nextChar();
                if (ch == '+' || ch == '-') {
                    nextChar();
                }
                while (ch >= '0' && ch <= '9') {
                    nextChar();
                }
            }
            String token = input.substring(start, pos);
            try {
                return Double.parseDouble(token);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid number: " + token);
            }
        }

        /** Reads an alphanumeric constant or function identifier and lowercases it for case-insensitive matching. */
        private String parseIdentifier() {
            int start = pos;
            while (ch != -1 && Character.isLetterOrDigit(ch)) {
                nextChar();
            }
            return input.substring(start, pos).toLowerCase(Locale.ROOT);
        }

        /** Parses comma-separated argument expressions inside a function call until the closing parenthesis. */
        private List<Double> parseArguments() {
            List<Double> args = new ArrayList<>();
            if (!eat(')')) {
                do {
                    args.add(parseExpression());
                } while (eat(','));
                if (!eat(')')) {
                    throw new IllegalArgumentException("Missing closing parenthesis in function call");
                }
            }
            return args;
        }

        /** Dispatches allowlisted math functions (sqrt, abs, round, floor, ceil, log, pow, min, max) with domain checks. */
        private double applyFunction(String name, List<Double> args) {
            return switch (name) {
                case "sqrt" -> {
                    requireArgs(name, args, 1);
                    if (args.get(0) < 0) {
                        throw new ArithmeticException("sqrt of negative number");
                    }
                    yield Math.sqrt(args.get(0));
                }
                case "abs" -> {
                    requireArgs(name, args, 1);
                    yield Math.abs(args.get(0));
                }
                case "round" -> {
                    requireArgs(name, args, 1);
                    yield Math.rint(args.get(0));
                }
                case "floor" -> {
                    requireArgs(name, args, 1);
                    yield Math.floor(args.get(0));
                }
                case "ceil" -> {
                    requireArgs(name, args, 1);
                    yield Math.ceil(args.get(0));
                }
                case "log" -> {
                    requireArgs(name, args, 1);
                    if (args.get(0) <= 0) {
                        throw new ArithmeticException("log requires positive argument");
                    }
                    yield Math.log(args.get(0));
                }
                case "pow" -> {
                    requireArgs(name, args, 2);
                    yield Math.pow(args.get(0), args.get(1));
                }
                case "min" -> {
                    requireMinArgs(name, args, 2);
                    yield args.stream().mapToDouble(Double::doubleValue).min().orElseThrow();
                }
                case "max" -> {
                    requireMinArgs(name, args, 2);
                    yield args.stream().mapToDouble(Double::doubleValue).max().orElseThrow();
                }
                default -> throw new IllegalArgumentException("Unknown function: " + name);
            };
        }

        /** Validates that a function received the exact required number of arguments. */
        private void requireArgs(String name, List<Double> args, int expected) {
            if (args.size() != expected) {
                throw new IllegalArgumentException(name + " expects " + expected + " argument(s), got " + args.size());
            }
        }

        /** Validates that a variadic function (min, max) received at least the minimum argument count. */
        private void requireMinArgs(String name, List<Double> args, int min) {
            if (args.size() < min) {
                throw new IllegalArgumentException(name + " expects at least " + min + " argument(s)");
            }
        }
    }
}
