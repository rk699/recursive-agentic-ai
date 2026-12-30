package com.example.recursiveagent.tool;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CalculatorToolsTest {

    private final CalculatorTools calculator = new CalculatorTools();

    @Test
    void evaluatesPrecedenceAndParentheses() {
        assertThat(calculator.calculate("2 + 3 * 4")).isEqualTo("14");
        assertThat(calculator.calculate("(2 + 3) * 4")).isEqualTo("20");
        assertThat(calculator.calculate("2 ^ 3 ^ 2")).isEqualTo("512");
    }

    @Test
    void evaluatesFunctionsAndConstants() {
        assertThat(calculator.calculate("sqrt(144) + abs(-8)")).isEqualTo("20");
        assertThat(calculator.calculate("round(1250 * pow(1.085, 6))")).isEqualTo("2039");
        assertThat(calculator.calculate("min(10, 4, 7) + max(2, 9)")).isEqualTo("13");
    }

    @Test
    void handlesErrorsGracefully() {
        assertThat(calculator.calculate("10 / 0")).startsWith("Error:");
        assertThat(calculator.calculate("sqrt(-1)")).startsWith("Error:");
        assertThat(calculator.calculate("unknownFunc(2)")).startsWith("Error:");
        assertThat(calculator.calculate(" ")).startsWith("Error:");
    }
}
