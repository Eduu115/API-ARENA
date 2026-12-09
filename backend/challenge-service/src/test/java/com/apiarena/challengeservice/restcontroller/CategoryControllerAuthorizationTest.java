package com.apiarena.challengeservice.restcontroller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import com.apiarena.challengeservice.model.dto.CategoryDTO;
import com.apiarena.challengeservice.model.dto.CreateCategoryRequest;
import com.apiarena.challengeservice.model.dto.UpdateCategoryRequest;
import com.apiarena.challengeservice.model.services.ICategoryService;

/**
 * Categories are shared by every challenge, so editing one is admin-only. Teachers can still
 * create new categories. Runs the controller behind real method security (no database).
 */
@SpringJUnitConfig(CategoryControllerAuthorizationTest.Config.class)
class CategoryControllerAuthorizationTest {

    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean
        ICategoryService categoryService() {
            return mock(ICategoryService.class);
        }

        @Bean
        CategoryController categoryController() {
            return new CategoryController();
        }
    }

    @Autowired CategoryController controller;
    @Autowired ICategoryService categoryService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        reset(categoryService);
    }

    @Test
    void update_asTeacher_isDenied() {
        authenticate("ROLE_TEACHER");

        assertThrows(AccessDeniedException.class,
                () -> controller.updateCategory(1L, new UpdateCategoryRequest()));

        verifyNoInteractions(categoryService);
    }

    @Test
    void update_asAdmin_isAllowed() {
        authenticate("ROLE_ADMIN");
        when(categoryService.updateCategory(eq(1L), any())).thenReturn(new CategoryDTO());

        assertThat(controller.updateCategory(1L, new UpdateCategoryRequest()).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }

    @Test
    void create_asTeacher_isStillAllowed() {
        authenticate("ROLE_TEACHER");
        when(categoryService.createCategory(any())).thenReturn(new CategoryDTO());

        assertThat(controller.createCategory(new CreateCategoryRequest()).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
    }

    private static void authenticate(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "user@apiarena.test", null, List.of(new SimpleGrantedAuthority(role))));
    }
}
