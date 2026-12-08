package org.aristonis.diwan.database;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.module.ModuleDescriptor;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.Optional;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.Test;

class CoreModuleDescriptorTest {

    private static final String COLLECTION_MODULE = "org.aristonis.diwan.collection";
    private static final String CONTRACTS_MODULE = "org.aristonis.diwan.contracts";
    private static final String COLLECTION_PACKAGE = "org.aristonis.diwan.collection";
    private static final String COLLECTION_PACKAGE_PATH = COLLECTION_PACKAGE.replace('.', '/');
    private static final String DESCRIPTOR_FILE = "module-info.class";

    @Test
    void coreRequiresTheCollectionModuleTransitively() throws Exception {
        // Arrange
        ModuleDescriptor descriptor = readOwnDescriptor();

        // Act
        Optional<ModuleDescriptor.Requires> collection = descriptor.requires().stream()
                .filter(requires -> requires.name().equals(COLLECTION_MODULE))
                .findFirst();

        // Assert
        assertTrue(collection.isPresent());
        assertTrue(collection.get().modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE));
    }

    @Test
    void coreRequiresTheContractsModuleTransitively() throws Exception {
        // Arrange
        ModuleDescriptor descriptor = readOwnDescriptor();

        // Act
        Optional<ModuleDescriptor.Requires> contracts = descriptor.requires().stream()
                .filter(requires -> requires.name().equals(CONTRACTS_MODULE))
                .findFirst();

        // Assert
        assertTrue(contracts.isPresent());
        assertTrue(contracts.get().modifiers().contains(ModuleDescriptor.Requires.Modifier.TRANSITIVE));
    }

    @Test
    void coreCodeHoldsNoCollectionClass() throws Exception {
        // Arrange
        Path location = codeSourceLocation();

        // Act
        boolean holdsCollection = containsCollectionEntries(location);

        // Assert
        assertFalse(holdsCollection);
    }

    @Test
    void coreHasNoQualifiedExport() throws Exception {
        // Arrange
        ModuleDescriptor descriptor = readOwnDescriptor();

        // Act
        boolean hasQualified = descriptor.exports().stream().anyMatch(ModuleDescriptor.Exports::isQualified);

        // Assert
        assertFalse(hasQualified);
    }

    @Test
    void coreExportsNoCollectionPackage() throws Exception {
        // Arrange
        ModuleDescriptor descriptor = readOwnDescriptor();

        // Act
        boolean exportsCollection = descriptor.exports().stream()
                .anyMatch(exports -> exports.source().startsWith(COLLECTION_PACKAGE));

        // Assert
        assertFalse(exportsCollection);
    }

    private static ModuleDescriptor readOwnDescriptor() throws IOException, URISyntaxException {
        Path location = codeSourceLocation();
        if (Files.isDirectory(location)) {
            return readFromDirectory(location);
        }
        return readFromJar(location);
    }

    private static Path codeSourceLocation() throws URISyntaxException {
        CodeSource codeSource = Rows.class.getProtectionDomain().getCodeSource();
        if (codeSource == null) {
            throw new IllegalStateException("No code source for " + Rows.class.getName());
        }
        return Path.of(codeSource.getLocation().toURI());
    }

    private static ModuleDescriptor readFromDirectory(Path directory) throws IOException {
        try (InputStream in = Files.newInputStream(directory.resolve(DESCRIPTOR_FILE))) {
            return ModuleDescriptor.read(in);
        }
    }

    private static ModuleDescriptor readFromJar(Path jarPath) throws IOException {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            ZipEntry entry = jar.getEntry(DESCRIPTOR_FILE);
            if (entry == null) {
                throw new IllegalStateException(DESCRIPTOR_FILE + " missing from " + jarPath);
            }
            try (InputStream in = jar.getInputStream(entry)) {
                return ModuleDescriptor.read(in);
            }
        }
    }

    private static boolean containsCollectionEntries(Path location) throws IOException {
        if (Files.isDirectory(location)) {
            return Files.exists(location.resolve(COLLECTION_PACKAGE_PATH));
        }
        String prefix = COLLECTION_PACKAGE_PATH + "/";
        try (JarFile jar = new JarFile(location.toFile())) {
            return jar.stream().anyMatch(entry -> entry.getName().startsWith(prefix));
        }
    }
}
