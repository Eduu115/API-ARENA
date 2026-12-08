package com.apiarena.authservice.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.apiarena.authservice.model.entities.TwoFactorCodePurpose;
import com.apiarena.authservice.model.entities.TwoFactorEmailCode;

public interface TwoFactorEmailCodeRepository extends JpaRepository<TwoFactorEmailCode, Long> {

    Optional<TwoFactorEmailCode> findFirstByUserIdAndPurposeOrderByCreatedAtDescIdDesc(
            Long userId, TwoFactorCodePurpose purpose);

    /** Counts one try only while the code is under the limit; returns 1 if it was counted. */
    @Modifying
    @Query("UPDATE TwoFactorEmailCode c SET c.attempts = c.attempts + 1 WHERE c.id = :id AND c.attempts < :max")
    int incrementAttemptsBelow(@Param("id") Long id, @Param("max") int max);

    /** Account erasure: removes every row of this user. */
    @Modifying
    @Query("DELETE FROM TwoFactorEmailCode c WHERE c.userId = :userId")
    int deleteAllForUser(@Param("userId") Long userId);
}
