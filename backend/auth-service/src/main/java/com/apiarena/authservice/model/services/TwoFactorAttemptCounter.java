package com.apiarena.authservice.model.services;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.apiarena.authservice.repository.TwoFactorEmailCodeRepository;

import lombok.RequiredArgsConstructor;

/**
 * Counts a try at an email code in its own transaction. A wrong code throws, and every caller of
 * {@link EmailTwoFactorCodeService#verify} is transactional, so a count saved in the caller's
 * transaction was rolled back with it and the 5-attempt limit never triggered. The conditional
 * UPDATE also keeps concurrent tries from going past the limit.
 */
@Service
@RequiredArgsConstructor
public class TwoFactorAttemptCounter {

    private final TwoFactorEmailCodeRepository codeRepository;

    /** True if the try was counted; false if the code had already used all its attempts. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean tryCount(Long codeId, int maxAttempts) {
        return codeRepository.incrementAttemptsBelow(codeId, maxAttempts) == 1;
    }
}
