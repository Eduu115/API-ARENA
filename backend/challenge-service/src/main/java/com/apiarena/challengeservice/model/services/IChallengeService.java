package com.apiarena.challengeservice.model.services;

import java.util.List;

import com.apiarena.challengeservice.model.dto.ChallengeDTO;
import com.apiarena.challengeservice.model.dto.ChallengePreviewDTO;
import com.apiarena.challengeservice.model.dto.ChallengeSummaryDTO;
import com.apiarena.challengeservice.model.dto.CreateChallengeRequest;
import com.apiarena.challengeservice.model.dto.UpdateChallengeRequest;

public interface IChallengeService {

    ChallengeDTO createChallenge(CreateChallengeRequest request, Long userId);

    List<ChallengeDTO> getMyChallenges(Long userId, boolean includeInactive);

    ChallengeDTO getChallengeById(Long id);

    ChallengeDTO getChallengeBySlug(String slug);

    ChallengePreviewDTO getChallengePreviewById(Long id);

    ChallengePreviewDTO getChallengePreviewBySlug(String slug);

    List<ChallengeSummaryDTO> getAllChallenges();

    List<ChallengeSummaryDTO> getChallengesByFilters(String difficulty, String category, String search);

    List<ChallengeSummaryDTO> getFeaturedChallenges();

    List<String> getAllCategories();

    /** Only an admin or the challenge's author ({@code createdBy}) may update it; others get 403. */
    ChallengeDTO updateChallenge(Long id, UpdateChallengeRequest request, Long userId, boolean admin);

    /** Only an admin or the challenge's author ({@code createdBy}) may delete it; others get 403. */
    void deleteChallenge(Long id, Long userId, boolean admin);
}
