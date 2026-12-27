package com.ice.iceenglish.modules.learning.repository;

import com.ice.iceenglish.modules.learning.entity.FavoriteVocabulary;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FavoriteVocabularyRepository extends JpaRepository<FavoriteVocabulary, UUID> {
    @Modifying
    @Query("delete from FavoriteVocabulary f where f.user.id = :userId")
    int deleteByUserId(@Param("userId") UUID userId);

    List<FavoriteVocabulary> findByUserUsernameOrderByCreatedAtDesc(String username);

    Optional<FavoriteVocabulary> findByUserUsernameAndWordIgnoreCaseAndMeaningIgnoreCase(
            String username, String word, String meaning);

    Optional<FavoriteVocabulary> findByIdAndUserUsername(UUID id, String username);
}
