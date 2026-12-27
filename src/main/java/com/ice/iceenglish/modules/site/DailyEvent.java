package com.ice.iceenglish.modules.site;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDate;

/** Số lượt của một việc trong một ngày. Không lưu ai đã làm. Ghi qua {@link EventCounter}. */
@Getter
@NoArgsConstructor
@Entity
@Table(name = "daily_events")
@IdClass(DailyEvent.Key.class)
public class DailyEvent {

    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {
        private LocalDate day;
        private String name;
    }

    @Id
    private LocalDate day;

    @Id
    @Column(length = 40)
    private String name;

    @Column(nullable = false)
    private Long total;
}
