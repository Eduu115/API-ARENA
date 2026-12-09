package com.apiarena.challengeservice.model.services;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.apiarena.challengeservice.model.dto.ChallengeDTO;
import com.apiarena.challengeservice.model.dto.ChallengePreviewDTO;
import com.apiarena.challengeservice.model.dto.ChallengeSummaryDTO;
import com.apiarena.challengeservice.model.dto.CreateChallengeRequest;
import com.apiarena.challengeservice.model.dto.UpdateChallengeRequest;
import com.apiarena.challengeservice.model.entities.Category;
import com.apiarena.challengeservice.model.entities.Challenge;
import com.apiarena.challengeservice.model.entities.RequiredEndpointRows;
import com.apiarena.challengeservice.model.repositories.CategoryRepository;
import com.apiarena.challengeservice.repository.ChallengeRepository;

@Service
public class ChallengeService implements IChallengeService {

    @Autowired
    private ChallengeRepository challengeRepository;
    
    @Autowired
    private CategoryRepository categoryRepository;

    @Autowired
    private NewChallengePublishedNotifier newChallengePublishedNotifier;

    @Override
    @Transactional
    public ChallengeDTO createChallenge(CreateChallengeRequest request, Long userId) {

        String slug = generateSlug(request.getTitle());

        if (challengeRepository.existsBySlug(slug)) {
            throw new IllegalArgumentException("Challenge with this title already exists");
        }

        Challenge.Difficulty difficulty;
        try {
            difficulty = Challenge.Difficulty.valueOf(request.getDifficulty().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid difficulty: " + request.getDifficulty());
        }

        if (request.getCategoryId() == null) {
            throw new IllegalArgumentException("Category ID is required");
        }
        Category category = categoryRepository.findById(request.getCategoryId())
                .orElseThrow(() -> new IllegalArgumentException("Category not found with id: " + request.getCategoryId()));

        Challenge challenge = new Challenge();
        challenge.setTitle(request.getTitle());
        challenge.setSlug(slug);
        challenge.setDescription(request.getDescription());
        challenge.setDifficulty(difficulty);
        challenge.setCategory(category);
        challenge.setRequiredEndpoints(request.getRequiredEndpoints());
        RequiredEndpointRows.sync(challenge, request.getRequiredEndpoints());
        challenge.setRequiredStatusCodes(request.getRequiredStatusCodes());
        challenge.setRequiredHeaders(request.getRequiredHeaders());
        challenge.setTestSuite(request.getTestSuite());
        challenge.setPerformanceRequirements(request.getPerformanceRequirements());
        challenge.setDesignCriteria(request.getDesignCriteria());
        challenge.setHints(request.getHints());
        challenge.setSolutionExplanation(request.getSolutionExplanation());
        challenge.setLearningObjectives(request.getLearningObjectives());
        challenge.setOrigin(Challenge.Origin.COMMUNITY);
        challenge.setCreatedBy(userId);
        challenge.setIsActive(false);

        if (request.getMaxScore() != null) {
            challenge.setMaxScore(request.getMaxScore());
        }
        if (request.getTimeLimitMinutes() != null) {
            challenge.setTimeLimitMinutes(request.getTimeLimitMinutes());
        }
        
        Challenge savedChallenge = challengeRepository.save(challenge);
        return ChallengeDTO.fromEntity(savedChallenge);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ChallengeDTO> getMyChallenges(Long userId, boolean includeInactive) {
        if (userId == null) {
            throw new IllegalArgumentException("User ID is required");
        }
        List<Challenge> list = includeInactive
                ? challengeRepository.findByCreatedByOrderByCreatedAtDesc(userId)
                : challengeRepository.findByCreatedByAndIsActiveTrueOrderByCreatedAtDesc(userId);
        return list.stream().map(ChallengeDTO::fromEntity).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ChallengeDTO getChallengeById(Long id) {
        Challenge challenge = challengeRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Challenge not found with id: " + id));
        return ChallengeDTO.fromEntity(challenge);
    }

    @Override
    @Transactional(readOnly = true)
    public ChallengeDTO getChallengeBySlug(String slug) {
        Challenge challenge = challengeRepository.findBySlug(slug)
                .orElseThrow(() -> new IllegalArgumentException("Challenge not found with slug: " + slug));
        return ChallengeDTO.fromEntity(challenge);
    }

    @Override
    public ChallengePreviewDTO getChallengePreviewById(Long id) {
        Challenge challenge = challengeRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Challenge not found with id: " + id));
        return ChallengePreviewDTO.fromEntity(challenge);
    }

    @Override
    public ChallengePreviewDTO getChallengePreviewBySlug(String slug) {
        Challenge challenge = challengeRepository.findBySlug(slug)
                .orElseThrow(() -> new IllegalArgumentException("Challenge not found with slug: " + slug));
        return ChallengePreviewDTO.fromEntity(challenge);
    }

    @Override
    public List<ChallengeSummaryDTO> getAllChallenges() {
        return challengeRepository.findByIsActiveTrue().stream()
                .map(ChallengeSummaryDTO::fromEntity)
                .toList();
    }

    @Override
    public List<ChallengeSummaryDTO> getChallengesByFilters(
            String difficulty,
            String category,
            String search
    ) {

        if (search != null && !search.isEmpty()) {
            return challengeRepository.searchChallenges(search).stream()
                    .map(ChallengeSummaryDTO::fromEntity)
                    .toList();
        }

        if (difficulty != null && category != null) {
            Challenge.Difficulty diff = Challenge.Difficulty.valueOf(difficulty.toUpperCase());
            Category cat = categoryRepository.findByName(category)
                    .orElseThrow(() -> new IllegalArgumentException("Category not found: " + category));
            return challengeRepository.findByDifficultyAndCategoryAndIsActiveTrue(diff, cat).stream()
                    .map(ChallengeSummaryDTO::fromEntity)
                    .toList();
        }

        if (difficulty != null) {
            Challenge.Difficulty diff = Challenge.Difficulty.valueOf(difficulty.toUpperCase());
            return challengeRepository.findByDifficultyAndIsActiveTrue(diff).stream()
                    .map(ChallengeSummaryDTO::fromEntity)
                    .toList();
        }

        if (category != null) {
            Category cat = categoryRepository.findByName(category)
                    .orElseThrow(() -> new IllegalArgumentException("Category not found: " + category));
            return challengeRepository.findByCategoryAndIsActiveTrue(cat).stream()
                    .map(ChallengeSummaryDTO::fromEntity)
                    .toList();
        }

        return getAllChallenges();
    }

    @Override
    public List<ChallengeSummaryDTO> getFeaturedChallenges() {
        return challengeRepository.findByFeaturedTrue().stream()
                .map(ChallengeSummaryDTO::fromEntity)
                .toList();
    }

    @Override
    public List<String> getAllCategories() {

        return categoryRepository.findAllByIsActiveOrderByDisplayOrderAsc(true)
                .stream()
                .map(Category::getName)
                .toList();
    }

    @Override
    @Transactional
    public ChallengeDTO updateChallenge(Long id, UpdateChallengeRequest request, Long userId, boolean admin) {
        Challenge challenge = challengeRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Challenge not found with id: " + id));
        assertCanManage(challenge, userId, admin);

        boolean wasActive = Boolean.TRUE.equals(challenge.getIsActive());

        if (request.getTitle() != null) {
            challenge.setTitle(request.getTitle());
            challenge.setSlug(generateSlug(request.getTitle()));
        }
        if (request.getDescription() != null) {
            challenge.setDescription(request.getDescription());
        }
        if (request.getDifficulty() != null) {
            challenge.setDifficulty(Challenge.Difficulty.valueOf(request.getDifficulty().toUpperCase()));
        }
        if (request.getCategoryId() != null) {
            Category category = categoryRepository.findById(request.getCategoryId())
                    .orElseThrow(() -> new IllegalArgumentException("Category not found with id: " + request.getCategoryId()));
            challenge.setCategory(category);
        }
        if (request.getMaxScore() != null) {
            challenge.setMaxScore(request.getMaxScore());
        }
        if (request.getTimeLimitMinutes() != null) {
            challenge.setTimeLimitMinutes(request.getTimeLimitMinutes());
        }
        if (request.getRequiredEndpoints() != null) {
            challenge.setRequiredEndpoints(request.getRequiredEndpoints());
            RequiredEndpointRows.sync(challenge, request.getRequiredEndpoints());
        }
        if (request.getRequiredStatusCodes() != null) {
            challenge.setRequiredStatusCodes(request.getRequiredStatusCodes());
        }
        if (request.getRequiredHeaders() != null) {
            challenge.setRequiredHeaders(request.getRequiredHeaders());
        }
        if (request.getTestSuite() != null) {
            challenge.setTestSuite(request.getTestSuite());
        }
        if (request.getPerformanceRequirements() != null) {
            challenge.setPerformanceRequirements(request.getPerformanceRequirements());
        }
        if (request.getDesignCriteria() != null) {
            challenge.setDesignCriteria(request.getDesignCriteria());
        }
        if (request.getIsActive() != null) {
            challenge.setIsActive(request.getIsActive());
        }
        if (request.getFeatured() != null) {
            challenge.setFeatured(request.getFeatured());
        }
        if (request.getHints() != null) {
            challenge.setHints(request.getHints());
        }
        if (request.getSolutionExplanation() != null) {
            challenge.setSolutionExplanation(request.getSolutionExplanation());
        }
        if (request.getLearningObjectives() != null) {
            challenge.setLearningObjectives(request.getLearningObjectives());
        }

        Challenge updatedChallenge = challengeRepository.save(challenge);
        if (!wasActive && Boolean.TRUE.equals(updatedChallenge.getIsActive())) {
            newChallengePublishedNotifier.notifyAsync(
                    updatedChallenge.getId(),
                    updatedChallenge.getTitle(),
                    updatedChallenge.getCreatedBy());
        }
        return ChallengeDTO.fromEntity(updatedChallenge);
    }

    @Override
    @Transactional
    public void deleteChallenge(Long id, Long userId, boolean admin) {
        Challenge challenge = challengeRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Challenge not found with id: " + id));
        assertCanManage(challenge, userId, admin);

        challenge.setIsActive(false);
        challengeRepository.save(challenge);
    }

    /**
     * Admins manage any challenge; anyone else only the ones they authored. A missing caller id
     * never matches, so a token without {@code userId} cannot claim a challenge whose
     * {@code createdBy} is NULL (seeded / console-authored rows).
     */
    private static void assertCanManage(Challenge challenge, Long userId, boolean admin) {
        if (admin) {
            return;
        }
        if (userId == null || !userId.equals(challenge.getCreatedBy())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You do not own this challenge");
        }
    }

    private String generateSlug(String title) {
        return title.toLowerCase()
                .replaceAll("[^a-z0-9\\s-]", "")
                .replaceAll("\\s+", "-")
                .replaceAll("-+", "-")
                .trim();
    }
}
