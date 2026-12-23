package dev.slotspace.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CsvTest {

    @Test
    void quotesOnlyWhatNeedsIt() {
        assertThat(Csv.of(List.of("a", "b"), List.of(Arrays.asList("x, \"y\"", null), List.of("two\nlines", 3))))
                .isEqualTo("\uFEFFa,b\r\n\"x, \"\"y\"\"\",\r\n\"two\nlines\",3\r\n");
    }

    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+91 98110", "-2", "@SUM(A1)", "\t=1"})
    void textIsNeverAFormula(String text) {
        assertThat(Csv.cell(text)).startsWith("'");
    }

    @Test
    void aNegativeNumberStaysANumber() {
        assertThat(Csv.cell(new BigDecimal("-2.50"))).isEqualTo("-2.50");
    }
}
