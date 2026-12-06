/**
 * Generic result contracts: read-only sequences that turn into JDK collections.
 *
 * <p>This package holds {@link org.aristonis.diwan.collection.Enumerable}. It depends on the JDK
 * only and has no dependency on the database packages, so any module can use its types without
 * pulling in the connection or the query builder. It does not hold row types, query types or
 * anything that talks to a database.
 */
package org.aristonis.diwan.collection;
