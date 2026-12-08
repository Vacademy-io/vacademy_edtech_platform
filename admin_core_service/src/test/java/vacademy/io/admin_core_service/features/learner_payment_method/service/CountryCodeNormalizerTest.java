package vacademy.io.admin_core_service.features.learner_payment_method.service;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CountryCodeNormalizerTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            // the exact inputs that failed on Vet Education with eWay V6053
            "'HK '|HK",
            "Hong Kong|HK",
            "Hong Kong SAR|HK",
            "hong kong s.a.r., china|HK",
            "au|AU",
            "Australia|AU",
            "AUS|AU",
            "New Zealand|NZ",
            "UK|GB",
            "United States|US",
            "the Netherlands|NL"
    })
    void resolvesFreeTextToAlpha2(String input, String expected) {
        assertEquals(expected, CountryCodeNormalizer.toAlpha2(input));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "Narnia", "ZZ"})
    void returnsNullWhenUnrecognised(String input) {
        assertNull(CountryCodeNormalizer.toAlpha2(input));
    }
}
