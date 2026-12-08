package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.aristonis.diwan.contracts.support.Arrayable;
import org.aristonis.diwan.database.query.CursorPage;
import org.aristonis.diwan.database.query.LengthAwarePage;
import org.aristonis.diwan.database.query.SimplePage;
import org.junit.jupiter.api.Test;

/** Result containers other than a single row do not implement the map-conversion contract. */
class ResultTypesAreNotArrayableTest {

    @Test
    void rowsIsNotArrayable() {
        assertFalse(Arrayable.class.isAssignableFrom(Rows.class));
    }

    @Test
    void loggedQueryIsNotArrayable() {
        assertFalse(Arrayable.class.isAssignableFrom(LoggedQuery.class));
    }

    @Test
    void pageTypesAreNotArrayable() {
        assertFalse(Arrayable.class.isAssignableFrom(LengthAwarePage.class));
        assertFalse(Arrayable.class.isAssignableFrom(SimplePage.class));
        assertFalse(Arrayable.class.isAssignableFrom(CursorPage.class));
    }
}
