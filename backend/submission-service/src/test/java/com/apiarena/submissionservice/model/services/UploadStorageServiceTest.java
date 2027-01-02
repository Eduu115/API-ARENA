package com.apiarena.submissionservice.model.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import com.apiarena.submissionservice.model.services.InvalidZipException.Code;

class UploadStorageServiceTest {

    @TempDir
    Path uploads;

    private final UploadStorageService service = new UploadStorageService();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "uploadDir", uploads.toString());
        ReflectionTestUtils.setField(service, "maxFileSize", 1_000_000L);
    }

    @Test
    void keepsAMavenProjectEvenInsideAFolder() throws IOException {
        assertTrue(Files.exists(Path.of(store("a.zip", zip("pom.xml", "src/A.java")))));
        assertTrue(Files.exists(Path.of(store("a.ZIP", zip("my-api/", "my-api/pom.xml")))));
        assertTrue(Files.exists(Path.of(store("a.zip", zip("1/2/3/4/5/pom.xml")))));
    }

    @Test
    void rejectsWhatCannotBeBuiltAndKeepsNothingOnDisk() throws IOException {
        byte[] good = zip("pom.xml", "src/A.java");
        byte[] fakeMagic = "PK\003\004 not really a zip".getBytes();

        assertEquals(Code.EMPTY, codeFor("a.zip", new byte[0]));
        assertEquals(Code.NOT_A_ZIP, codeFor("a.rar", good));
        assertEquals(Code.NOT_A_ZIP, codeFor("a.zip", "plain text".getBytes()));
        assertEquals(Code.NOT_A_ZIP, codeFor("a.zip", fakeMagic));
        assertEquals(Code.NOT_A_ZIP, codeFor("a.zip", Arrays.copyOf(good, good.length / 2)));
        assertEquals(Code.TOO_LARGE, codeFor("a.zip", new byte[1_000_001]));
        assertEquals(Code.NO_POM, codeFor("a.zip", zip("package.json", "not-a-pom.xml")));
        assertEquals(Code.NO_POM, codeFor("a.zip", zip("1/2/3/4/5/6/pom.xml")));
        try (var left = Files.list(uploads)) {
            assertEquals(0, left.count());
        }
    }

    private String store(String name, byte[] content) {
        return service.storeZip(new MockMultipartFile("file", name, "application/zip", content), 1L);
    }

    private Code codeFor(String name, byte[] content) {
        return assertThrows(InvalidZipException.class, () -> store(name, content)).getCode();
    }

    private static byte[] zip(String... names) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String name : names) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(name.getBytes());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
