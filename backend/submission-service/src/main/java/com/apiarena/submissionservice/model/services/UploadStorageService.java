package com.apiarena.submissionservice.model.services;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class UploadStorageService {

    @Value("${submission.upload-dir:uploads}")
    private String uploadDir;

    @Value("${submission.max-file-size:52428800}")
    private long maxFileSize;

    /** sandbox-service looks for the pom.xml this many levels deep. */
    private static final int MAX_POM_DEPTH = 6;

    public String storeZip(MultipartFile file, Long submissionId) {

        if (file == null || file.isEmpty()) {
            throw new InvalidZipException(InvalidZipException.Code.EMPTY, "File is required");
        }

        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.toLowerCase().endsWith(".zip")) {
            throw new InvalidZipException(InvalidZipException.Code.NOT_A_ZIP, "Only ZIP files are allowed");
        }

        if (file.getSize() > maxFileSize) {
            throw new InvalidZipException(InvalidZipException.Code.TOO_LARGE,
                    "File size exceeds maximum allowed (" + (maxFileSize / 1024 / 1024)
                    + " MB). Please upload a lean ZIP with only challenge-related source and config files.");
        }

        try {
            Path basePath = Paths.get(uploadDir).toAbsolutePath();
            Files.createDirectories(basePath);

            String safeName = submissionId + "_" + UUID.randomUUID().toString().substring(0, 8) + ".zip";
            Path targetPath = basePath.resolve(safeName);

            file.transferTo(targetPath.toFile());
            try {
                checkProject(targetPath);
            } catch (InvalidZipException e) {
                Files.deleteIfExists(targetPath);
                throw e;
            }

            return targetPath.toString();
        } catch (IOException e) {
            throw new IllegalArgumentException("Failed to store file: " + e.getMessage());
        }
    }

    /** Reads only the list of files, so a ZIP bomb costs nothing here. */
    static void checkProject(Path zip) throws IOException {
        try (ZipFile file = new ZipFile(zip.toFile())) {
            boolean hasPom = file.stream().map(e -> e.getName()).anyMatch(name ->
                    (name.equals("pom.xml") || name.endsWith("/pom.xml"))
                            && name.chars().filter(c -> c == '/').count() < MAX_POM_DEPTH);
            if (!hasPom) {
                throw new InvalidZipException(InvalidZipException.Code.NO_POM, "The ZIP has no pom.xml");
            }
        } catch (ZipException e) {
            throw new InvalidZipException(InvalidZipException.Code.NOT_A_ZIP, "The file is not a valid ZIP or is damaged");
        }
    }

    public Path getZipPath(String relativePath) {
        return Paths.get(relativePath);
    }
}
