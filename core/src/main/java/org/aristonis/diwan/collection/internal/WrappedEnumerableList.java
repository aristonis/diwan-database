package org.aristonis.diwan.collection.internal;

import java.util.List;
import java.util.RandomAccess;
import org.aristonis.diwan.collection.AbstractEnumerableList;

/** A read-only enumerable list that reads straight from the list it was given. */
final class WrappedEnumerableList<T> extends AbstractEnumerableList<T> implements RandomAccess {

    private final List<T> elements;

    WrappedEnumerableList(List<T> elements) {
        this.elements = elements;
    }

    @Override
    public T get(int index) {
        return elements.get(index);
    }

    @Override
    public int size() {
        return elements.size();
    }
}
