package com.apiarena.submissionservice.model.services;

import lombok.Getter;

/** The uploaded file is not a project that can be built. The code is what the site translates. */
@Getter
public class InvalidZipException extends RuntimeException {

    public enum Code { EMPTY, NOT_A_ZIP, TOO_LARGE, NO_POM }

    private final Code code;

    public InvalidZipException(Code code, String message) {
        super(message);
        this.code = code;
    }
}
