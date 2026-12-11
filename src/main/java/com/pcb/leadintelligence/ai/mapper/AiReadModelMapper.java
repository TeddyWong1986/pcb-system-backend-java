package com.pcb.leadintelligence.ai.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * AI 模块的只读投影（跨表读取）：联系人、交易记录、收件箱消息。
 *
 * <p>为什么在 AI 模块里写 SQL 而不是调用其他模块的 Mapper：包约定要求跨模块通过 service 交互，
 * 但这里只需要「若干列」的只读快照，且行数按公司聚合（不是逐行查询）。用本模块自有的
 * 投影 SQL 可以避免把 AI 的展示口径绑到 CRM 实体演进上，也不引入跨模块实体依赖。
 */
@Mapper
public interface AiReadModelMapper {

    /** 未归档联系人（AI 只看职务与邮箱验证状态，不读取邮箱地址本身）。 */
    @Select("""
            SELECT id, full_name, job_title, email_status
              FROM contacts
             WHERE owner_id = #{ownerId} AND company_id = #{companyId} AND archived_at IS NULL
             ORDER BY id ASC
            """)
    List<ContactRow> contacts(@Param("ownerId") Long ownerId, @Param("companyId") Long companyId);

    /** 公司交易行（AI 只读 PCB 相关列；金额按币种原样给出，不做换算）。 */
    @Select("""
            SELECT id, hs_code, description, shipment_date, value, currency, exporter, pcb_relevance
              FROM trade_records
             WHERE owner_id = #{ownerId} AND company_id = #{companyId}
             ORDER BY shipment_date DESC, id DESC
            """)
    List<TradeRow> trades(@Param("ownerId") Long ownerId, @Param("companyId") Long companyId);

    /** 校验 AI 输出的证据引用：只承认属于本 Owner、本公司的交易 ID。 */
    @Select("""
            <script>
            SELECT id FROM trade_records
             WHERE owner_id = #{ownerId} AND company_id = #{companyId}
               AND id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>
            </script>
            """)
    List<Long> verifiedTradeIds(@Param("ownerId") Long ownerId,
                                @Param("companyId") Long companyId,
                                @Param("ids") List<Long> ids);

    /**
     * 收件箱消息快照。J14（IMAP 同步）尚未交付，表里可能没有正文列，
     * 因此回复分析只能用 {@code subject}；缺正文属于已知依赖，不伪造内容。
     */
    @Select("""
            SELECT id, subject, from_email
              FROM email_inbox_messages
             WHERE owner_id = #{ownerId} AND id = #{id}
            """)
    InboxRow findInbox(@Param("ownerId") Long ownerId, @Param("id") long id);

    class ContactRow {

        private Long id;
        private String fullName;
        private String jobTitle;
        private String emailStatus;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getFullName() {
            return fullName;
        }

        public void setFullName(String fullName) {
            this.fullName = fullName;
        }

        public String getJobTitle() {
            return jobTitle;
        }

        public void setJobTitle(String jobTitle) {
            this.jobTitle = jobTitle;
        }

        public String getEmailStatus() {
            return emailStatus;
        }

        public void setEmailStatus(String emailStatus) {
            this.emailStatus = emailStatus;
        }
    }

    class TradeRow {

        private Long id;
        private String hsCode;
        private String description;
        private LocalDate shipmentDate;
        private BigDecimal value;
        private String currency;
        private String exporter;
        private String pcbRelevance;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getHsCode() {
            return hsCode;
        }

        public void setHsCode(String hsCode) {
            this.hsCode = hsCode;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public LocalDate getShipmentDate() {
            return shipmentDate;
        }

        public void setShipmentDate(LocalDate shipmentDate) {
            this.shipmentDate = shipmentDate;
        }

        public BigDecimal getValue() {
            return value;
        }

        public void setValue(BigDecimal value) {
            this.value = value;
        }

        public String getCurrency() {
            return currency;
        }

        public void setCurrency(String currency) {
            this.currency = currency;
        }

        public String getExporter() {
            return exporter;
        }

        public void setExporter(String exporter) {
            this.exporter = exporter;
        }

        public String getPcbRelevance() {
            return pcbRelevance;
        }

        public void setPcbRelevance(String pcbRelevance) {
            this.pcbRelevance = pcbRelevance;
        }
    }

    class InboxRow {

        private Long id;
        private String subject;
        private String fromEmail;

        public Long getId() {
            return id;
        }

        public void setId(Long id) {
            this.id = id;
        }

        public String getSubject() {
            return subject;
        }

        public void setSubject(String subject) {
            this.subject = subject;
        }

        public String getFromEmail() {
            return fromEmail;
        }

        public void setFromEmail(String fromEmail) {
            this.fromEmail = fromEmail;
        }
    }
}
