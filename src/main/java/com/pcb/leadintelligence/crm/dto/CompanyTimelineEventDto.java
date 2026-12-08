package com.pcb.leadintelligence.crm.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * {@code CompanyTimelineEvent}：单条时间线索引。
 *
 * <p>{@code ref} 为 {@code null} 表示纯文本事件（无对应实体）；{@code tone} 为
 * {@code null} 表示中性事件。
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public class CompanyTimelineEventDto {

    private java.time.Instant at;
    private String category;
    private String type;
    private String title;
    private String detail;
    private Ref ref;
    private String tone;

    public CompanyTimelineEventDto() {
    }

    public CompanyTimelineEventDto(java.time.Instant at, String category, String type,
                                   String title, String detail, Ref ref, String tone) {
        this.at = at;
        this.category = category;
        this.type = type;
        this.title = title;
        this.detail = detail;
        this.ref = ref;
        this.tone = tone;
    }

    public java.time.Instant getAt() {
        return at;
    }

    public void setAt(java.time.Instant at) {
        this.at = at;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public Ref getRef() {
        return ref;
    }

    public void setRef(Ref ref) {
        this.ref = ref;
    }

    public String getTone() {
        return tone;
    }

    public void setTone(String tone) {
        this.tone = tone;
    }

    /** {@code ref.kind} / {@code ref.id} / {@code ref.route}。 */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public static class Ref {

        private String kind;
        private String id;
        private String route;

        public Ref(String kind, String id, String route) {
            this.kind = kind;
            this.id = id;
            this.route = route;
        }

        public String getKind() {
            return kind;
        }

        public String getId() {
            return id;
        }

        public String getRoute() {
            return route;
        }
    }
}
