package com.codechallenge.judging.judging_service.execution;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public record OutputRule(Mode mode, Set<Integer> numericPositions, BigDecimal absolute, BigDecimal relative) {
    public enum Mode {
        EXACT,
        TOKEN,
        NUMERIC
    }

    public static final OutputRule TOKEN = new OutputRule(Mode.TOKEN, Set.of(), null, null);
    public static final OutputRule EXACT = new OutputRule(Mode.EXACT, Set.of(), null, null);
    private static final Pattern NUMBER =
            Pattern.compile("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");
    private static final Pattern WORD = Pattern.compile("[^\\x09-\\x0d\\x20]+");

    public OutputRule {
        Objects.requireNonNull(mode);
        numericPositions = Set.copyOf(numericPositions);
        if (mode == Mode.NUMERIC) {
            if (numericPositions.isEmpty()
                    || numericPositions.stream().anyMatch(i -> i < 1)
                    || !bounded(absolute)
                    || !bounded(relative)
                    || absolute.signum() < 0
                    || relative.signum() < 0) throw new IllegalArgumentException("Invalid numeric rule");
        } else if (!numericPositions.isEmpty() || absolute != null || relative != null) {
            throw new IllegalArgumentException("Unexpected numeric options");
        }
    }

    // One character per byte, including malformed UTF-8. No replacement or Unicode folding.
    boolean matches(byte[] expected, byte[] actual) {
        String reference = new String(expected, StandardCharsets.ISO_8859_1);
        String output = new String(actual, StandardCharsets.ISO_8859_1);
        if (mode == Mode.EXACT) return reference.replace("\r\n", "\n").equals(output.replace("\r\n", "\n"));
        var left = WORD.matcher(reference);
        var right = WORD.matcher(output);
        boolean same = true;
        int index = 0;
        int checked = 0;
        while (left.find()) {
            boolean present = right.find();
            if (numericPositions.contains(++index)) {
                checked++;
                BigDecimal y = parse(left.group());
                if (y == null) throw new IllegalArgumentException("Invalid reference number");
                BigDecimal x = present ? parse(right.group()) : null;
                same &= x != null && x.subtract(y).abs().compareTo(absolute.max(relative.multiply(y.abs()))) <= 0;
            } else {
                same &= present && left.group().equals(right.group());
            }
        }
        if (checked != numericPositions.size()) throw new IllegalArgumentException("Missing reference number");
        return same && !right.find();
    }

    private static boolean bounded(BigDecimal value) {
        return value != null && value.precision() <= 256 && Math.abs((long) value.scale()) <= 1024;
    }

    private static BigDecimal parse(String token) {
        if (token.length() > 256 || !NUMBER.matcher(token).matches()) return null;
        try {
            BigDecimal value = new BigDecimal(token);
            return bounded(value) ? value : null;
        } catch (NumberFormatException invalid) {
            return null;
        }
    }
}
