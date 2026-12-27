package com.ice.iceenglish.modules.campaign;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CampaignRoundRepository extends JpaRepository<CampaignRound, Integer> {

    List<CampaignRound> findAllByOrderByWeekDesc();
}
