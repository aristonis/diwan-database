package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ConnectionBuilderRetryPolicyTest {

    @Test
    void refusesANullPolicyNamingTheArgument() {
        ConnectionBuilder builder = Connection.builder();

        NullPointerException refused = assertThrows(NullPointerException.class, () -> builder.retryPolicy(null));

        assertEquals("policy", refused.getMessage());
    }

    @Test
    void returnsTheBuilderForChaining() {
        ConnectionBuilder builder = Connection.builder();

        assertSame(builder, builder.retryPolicy(RetryPolicy.NEVER));
    }
}
