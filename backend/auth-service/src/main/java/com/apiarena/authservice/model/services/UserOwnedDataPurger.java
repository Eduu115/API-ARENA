package com.apiarena.authservice.model.services;

import org.springframework.stereotype.Service;

import com.apiarena.authservice.repository.TwoFactorEmailCodeRepository;
import com.apiarena.authservice.repository.UserProfileBadgeRepository;
import com.apiarena.authservice.repository.UserStreakStateRepository;
import com.apiarena.authservice.repository.UserTwoFactorMethodRepository;
import com.apiarena.authservice.repository.UserWeeklyProgressRepository;
import com.apiarena.authservice.repository.UserWeeklyStreakChallengeRepository;

import lombok.RequiredArgsConstructor;

/**
 * Deletes the auth-owned rows that hang off a user before the user row is deleted.
 *
 * init-db.sql gives these tables ON DELETE CASCADE, but in production some of them were created by
 * Hibernate first and got either no foreign key (the rows were left behind) or a NO ACTION one
 * (user_profile_badges: the delete failed). alter-align-foreign-keys-with-init-db.sql fixes the
 * schema; deleting them here as well keeps erasure correct whatever the schema says.
 */
@Service
@RequiredArgsConstructor
public class UserOwnedDataPurger {

    private final UserProfileBadgeRepository profileBadgeRepository;
    private final UserStreakStateRepository streakStateRepository;
    private final UserWeeklyProgressRepository weeklyProgressRepository;
    private final UserWeeklyStreakChallengeRepository weeklyStreakChallengeRepository;
    private final UserTwoFactorMethodRepository twoFactorMethodRepository;
    private final TwoFactorEmailCodeRepository twoFactorEmailCodeRepository;

    /** Must run inside the caller's transaction, before the user row is deleted. */
    public void purge(Long userId) {
        profileBadgeRepository.deleteAllForUser(userId);
        streakStateRepository.deleteAllForUser(userId);
        weeklyProgressRepository.deleteAllForUser(userId);
        weeklyStreakChallengeRepository.deleteAllForUser(userId);
        twoFactorMethodRepository.deleteAllForUser(userId);
        twoFactorEmailCodeRepository.deleteAllForUser(userId);
    }
}
