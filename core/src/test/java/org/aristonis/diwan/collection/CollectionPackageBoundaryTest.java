package org.aristonis.diwan.collection;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class CollectionPackageBoundaryTest {

    private static final Path COLLECTION_SOURCES = Path.of("src/main/java/org/aristonis/diwan/collection");

    private static List<Path> sources() throws IOException {
        try (Stream<Path> walk = Files.walk(COLLECTION_SOURCES)) {
            return walk.filter(path -> path.toString().endsWith(".java")).collect(Collectors.toList());
        }
    }

    @Test
    void sourceFolderExistsAndHoldsJavaFiles() throws IOException {
        assertTrue(Files.isDirectory(COLLECTION_SOURCES));
        assertFalse(sources().isEmpty());
    }

    @Test
    void noFileImportsTheDatabasePackage() throws IOException {
        for (Path file : sources()) {
            boolean hasImport = Files.readAllLines(file).stream()
                    .anyMatch(line -> line.trim().startsWith("import org.aristonis.diwan.database"));

            assertFalse(hasImport, file.getFileName() + " imports the database package");
        }
    }

    @Test
    void noFileUsesAFullyQualifiedDatabaseReference() throws IOException {
        for (Path file : sources()) {
            String content = Files.readString(file);

            assertFalse(content.contains("org.aristonis.diwan.database."),
                    file.getFileName() + " references the database package");
        }
    }
}
