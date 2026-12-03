package dev.nexus.core.util;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A small, safe math formula read from config files, such as {@code "100 * level ^ 1.5 + 50"}.
 * <p>
 * Supports numbers, variables (letters, digits, {@code _}), {@code + - * / % ^}, parentheses, unary minus and the
 * functions {@code min(a,b) max(a,b) floor(x) ceil(x) round(x) sqrt(x) abs(x) log(x) pow(a,b)}. Nothing else: no
 * method calls, no scripting engine. {@link #parse} checks the text once (throwing {@link IllegalArgumentException}
 * with the position of the problem); {@link #eval} is then cheap and never throws for unknown variables (they are 0).
 * Results that are not finite become 0.
 */
public final class Formula {

    private static final Set<String> FUNCTIONS = Set.of("min", "max", "floor", "ceil", "round", "sqrt", "abs", "log", "pow");

    private final String text;
    private final Node root;

    private Formula(String text, Node root) {
        this.text = text;
        this.root = root;
    }

    /** Parses a formula, checking that it only uses the given variables (empty set = any variable). */
    public static Formula parse(String text, Set<String> allowedVariables) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("empty formula");
        }
        Parser p = new Parser(text, allowedVariables);
        Node n = p.expression();
        p.skip();
        if (p.pos < text.length()) {
            throw new IllegalArgumentException("unexpected '" + text.charAt(p.pos) + "' at position " + (p.pos + 1)
                    + " in \"" + text + "\"");
        }
        return new Formula(text, n);
    }

    /** Parses a formula, or returns the fallback (and logs why) when the text is invalid. */
    public static Formula parseOr(String text, String fallback, Set<String> allowedVariables,
                                  java.util.logging.Logger log, String where) {
        try {
            return parse(text, allowedVariables);
        } catch (IllegalArgumentException e) {
            if (log != null) {
                log.warning("Invalid formula at " + where + ": " + e.getMessage() + ". Using \"" + fallback + "\".");
            }
            return parse(fallback, allowedVariables);
        }
    }

    public double eval(Map<String, Double> variables) {
        double v = root.eval(variables == null ? Map.of() : variables);
        return Double.isFinite(v) ? v : 0;
    }

    /** Shortcut for one variable. */
    public double eval(String name, double value) {
        Map<String, Double> m = new HashMap<>(2);
        m.put(name, value);
        return eval(m);
    }

    public String text() {
        return text;
    }

    @Override
    public String toString() {
        return text;
    }

    private interface Node {
        double eval(Map<String, Double> vars);
    }

    private static final class Parser {
        private final String s;
        private final Set<String> allowed;
        private int pos;

        Parser(String s, Set<String> allowed) {
            this.s = s;
            this.allowed = allowed;
        }

        void skip() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
        }

        boolean eat(char c) {
            skip();
            if (pos < s.length() && s.charAt(pos) == c) {
                pos++;
                return true;
            }
            return false;
        }

        Node expression() {
            Node left = term();
            while (true) {
                if (eat('+')) {
                    Node a = left, b = term();
                    left = v -> a.eval(v) + b.eval(v);
                } else if (eat('-')) {
                    Node a = left, b = term();
                    left = v -> a.eval(v) - b.eval(v);
                } else {
                    return left;
                }
            }
        }

        Node term() {
            Node left = power();
            while (true) {
                if (eat('*')) {
                    Node a = left, b = power();
                    left = v -> a.eval(v) * b.eval(v);
                } else if (eat('/')) {
                    Node a = left, b = power();
                    left = v -> a.eval(v) / b.eval(v);
                } else if (eat('%')) {
                    Node a = left, b = power();
                    left = v -> a.eval(v) % b.eval(v);
                } else {
                    return left;
                }
            }
        }

        Node power() {
            Node base = unary();
            if (eat('^')) {
                Node exp = power(); // right-associative
                return v -> Math.pow(base.eval(v), exp.eval(v));
            }
            return base;
        }

        Node unary() {
            if (eat('-')) {
                Node n = unary();
                return v -> -n.eval(v);
            }
            if (eat('+')) {
                return unary();
            }
            return atom();
        }

        Node atom() {
            skip();
            if (pos >= s.length()) {
                throw new IllegalArgumentException("formula ends too early: \"" + s + "\"");
            }
            if (eat('(')) {
                Node n = expression();
                if (!eat(')')) {
                    throw new IllegalArgumentException("missing ')' at position " + (pos + 1) + " in \"" + s + "\"");
                }
                return n;
            }
            char c = s.charAt(pos);
            if (Character.isDigit(c) || c == '.') {
                int start = pos;
                while (pos < s.length() && (Character.isDigit(s.charAt(pos)) || s.charAt(pos) == '.')) {
                    pos++;
                }
                String num = s.substring(start, pos);
                try {
                    double d = Double.parseDouble(num);
                    return v -> d;
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("bad number '" + num + "' in \"" + s + "\"");
                }
            }
            if (Character.isLetter(c) || c == '_') {
                int start = pos;
                while (pos < s.length() && (Character.isLetterOrDigit(s.charAt(pos)) || s.charAt(pos) == '_')) {
                    pos++;
                }
                String name = s.substring(start, pos).toLowerCase(Locale.ROOT);
                skip();
                if (pos < s.length() && s.charAt(pos) == '(') {
                    return function(name);
                }
                if (allowed != null && !allowed.isEmpty() && !allowed.contains(name)) {
                    throw new IllegalArgumentException("unknown variable '" + name + "' in \"" + s + "\" (allowed: "
                            + String.join(", ", allowed) + ")");
                }
                return v -> v.getOrDefault(name, 0.0);
            }
            throw new IllegalArgumentException("unexpected '" + c + "' at position " + (pos + 1) + " in \"" + s + "\"");
        }

        Node function(String name) {
            if (!FUNCTIONS.contains(name)) {
                throw new IllegalArgumentException("unknown function '" + name + "' in \"" + s + "\"");
            }
            eat('(');
            Node a = expression();
            Node b = null;
            if (eat(',')) {
                b = expression();
            }
            if (!eat(')')) {
                throw new IllegalArgumentException("missing ')' after " + name + " in \"" + s + "\"");
            }
            boolean two = name.equals("min") || name.equals("max") || name.equals("pow");
            if (two != (b != null)) {
                throw new IllegalArgumentException(name + " takes " + (two ? "2 values" : "1 value") + " in \"" + s + "\"");
            }
            Node x = a, y = b;
            return switch (name) {
                case "min" -> v -> Math.min(x.eval(v), y.eval(v));
                case "max" -> v -> Math.max(x.eval(v), y.eval(v));
                case "pow" -> v -> Math.pow(x.eval(v), y.eval(v));
                case "floor" -> v -> Math.floor(x.eval(v));
                case "ceil" -> v -> Math.ceil(x.eval(v));
                case "round" -> v -> Math.round(x.eval(v));
                case "sqrt" -> v -> Math.sqrt(x.eval(v));
                case "abs" -> v -> Math.abs(x.eval(v));
                default -> v -> Math.log(x.eval(v));
            };
        }
    }
}
