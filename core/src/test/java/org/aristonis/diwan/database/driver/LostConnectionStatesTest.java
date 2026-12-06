package org.aristonis.diwan.database.driver;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LostConnectionStatesTest {

    @ParameterizedTest
    @ValueSource(strings = {"08000", "08001", "08003", "08006", "08007", "08S01", "57P01", "57P02", "57P03", "57P05"})
    void connectionAndServerShutdownStatesAreLost(String state) {
        assertTrue(LostConnectionStates.isLost(state));
    }

    @ParameterizedTest
    @ValueSource(strings = {"57014", "55P03", "40001", "57P04", "23505", "42P01", "00000"})
    void otherStatesAreNotLost(String state) {
        assertFalse(LostConnectionStates.isLost(state));
    }

    @Test
    void aNullStateIsNotLost() {
        assertFalse(LostConnectionStates.isLost(null));
    }

    @Test
    void anEmptyStateIsNotLost() {
        assertFalse(LostConnectionStates.isLost(""));
    }
}
