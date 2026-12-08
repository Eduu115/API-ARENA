package com.apiarena.authservice.model.services;

import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.apiarena.authservice.repository.TwoFactorEmailCodeRepository;
import com.apiarena.authservice.repository.UserProfileBadgeRepository;
import com.apiarena.authservice.repository.UserStreakStateRepository;
import com.apiarena.authservice.repository.UserTwoFactorMethodRepository;
import com.apiarena.authservice.repository.UserWeeklyProgressRepository;
import com.apiarena.authservice.repository.UserWeeklyStreakChallengeRepository;

/** Erasure must not depend on the schema's ON DELETE: every user-owned auth row goes first. */
@ExtendWith(MockitoExtension.class)
class UserOwnedDataPurgerTest {

    @Mock UserProfileBadgeRepository profileBadgeRepository;
    @Mock UserStreakStateRepository streakStateRepository;
    @Mock UserWeeklyProgressRepository weeklyProgressRepository;
    @Mock UserWeeklyStreakChallengeRepository weeklyStreakChallengeRepository;
    @Mock UserTwoFactorMethodRepository twoFactorMethodRepository;
    @Mock TwoFactorEmailCodeRepository twoFactorEmailCodeRepository;
    @InjectMocks UserOwnedDataPurger purger;

    @Test
    void deletesEveryUserOwnedTable() {
        purger.purge(42L);
        verify(profileBadgeRepository).deleteAllForUser(42L);
        verify(streakStateRepository).deleteAllForUser(42L);
        verify(weeklyProgressRepository).deleteAllForUser(42L);
        verify(weeklyStreakChallengeRepository).deleteAllForUser(42L);
        verify(twoFactorMethodRepository).deleteAllForUser(42L);
        verify(twoFactorEmailCodeRepository).deleteAllForUser(42L);
    }
}
