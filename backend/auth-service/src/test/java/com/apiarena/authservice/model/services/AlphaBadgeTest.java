package com.apiarena.authservice.model.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.apiarena.authservice.model.entities.ProfileBadgeDefinition;
import com.apiarena.authservice.model.entities.User;
import com.apiarena.authservice.model.entities.UserProfileBadge;
import com.apiarena.authservice.repository.ProfileBadgeDefinitionRepository;
import com.apiarena.authservice.repository.UserProfileBadgeRepository;
import com.apiarena.authservice.repository.UserRepository;

class AlphaBadgeTest {

    private final UserRepository users = mock(UserRepository.class);
    private final ProfileBadgeDefinitionRepository definitions = mock(ProfileBadgeDefinitionRepository.class);
    private final UserProfileBadgeRepository owned = mock(UserProfileBadgeRepository.class);
    private final ProfileBadgeService service = new ProfileBadgeService(
            users, definitions, owned, mock(WeeklyStreakService.class));

    @BeforeEach
    void setUp() {
        ProfileBadgeDefinition alpha = new ProfileBadgeDefinition();
        alpha.setId(1L);
        alpha.setCode("ALPHA");
        when(definitions.findByCode("ALPHA")).thenReturn(Optional.of(alpha));
        when(definitions.findAllByOrderBySortOrderAsc()).thenReturn(List.of(alpha));

        User user = new User();
        user.setId(7L);
        user.setCreatedAt(LocalDateTime.of(2027, 1, 2, 12, 0));
        when(users.findById(7L)).thenReturn(Optional.of(user));
    }

    @Test
    void grantsTheBadgeAlreadyShownWhileTheAlphaIsOpen() {
        service.getDisplayedForPublicUser(7L);

        assertThat(saved().isDisplayed()).isTrue();
    }

    @Test
    void grantsItHiddenWhenTheProfileIsFull() {
        when(owned.countByUser_IdAndDisplayedTrue(7L)).thenReturn(5L);

        service.getDisplayedForPublicUser(7L);

        assertThat(saved().isDisplayed()).isFalse();
    }

    @Test
    void doesNotShowItAgainToAUserWhoHidIt() {
        when(owned.existsByUser_IdAndBadge_Id(7L, 1L)).thenReturn(true);

        service.getDisplayedForPublicUser(7L);

        verify(owned, never()).save(any());
    }

    @Test
    void stopsAtTheClosingDate() {
        LocalDateTime end = LocalDateTime.of(2027, 6, 1, 0, 0);

        assertThat(AlphaSeason.includes(end.minusSeconds(1), end)).isTrue();
        assertThat(AlphaSeason.includes(end, end)).isFalse();
        assertThat(AlphaSeason.includes(null, null)).isFalse();
    }

    private UserProfileBadge saved() {
        ArgumentCaptor<UserProfileBadge> badge = ArgumentCaptor.forClass(UserProfileBadge.class);
        verify(owned).save(badge.capture());
        return badge.getValue();
    }
}
