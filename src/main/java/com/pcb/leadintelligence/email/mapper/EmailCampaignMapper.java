package com.pcb.leadintelligence.email.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.pcb.leadintelligence.email.domain.EmailCampaign;
import com.pcb.leadintelligence.email.domain.EmailCampaignTarget;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * Campaign Mapper（email_campaigns + email_campaign_targets，迁移 V12）。
 *
 * <p>逐收件人审批：每个收件人独立预检（EmailPrecheckService），通过的入队发送作业，
 * 拦截的标 BLOCKED 并保留原因；整批不得因一条拦截而失败。
 */
@Mapper
public interface EmailCampaignMapper {

    @Insert("""
            INSERT INTO email_campaigns
                (id, owner_id, name, template_id, account_id, status, schedule_at,
                 approved_at, approved_by, target_count, sent_count, blocked_count,
                 created_at, updated_at, version)
            VALUES
                (#{campaign.id}, #{campaign.ownerId}, #{campaign.name}, #{campaign.templateId},
                 #{campaign.accountId}, #{campaign.status}, #{campaign.scheduleAt},
                 #{campaign.approvedAt}, #{campaign.approvedBy}, #{campaign.targetCount},
                 #{campaign.sentCount}, #{campaign.blockedCount}, now(), now(), 0)
            """)
    int insert(@Param("campaign") EmailCampaign campaign);

    @Select("""
            SELECT * FROM email_campaigns
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    EmailCampaign findById(@Param("ownerId") long ownerId, @Param("id") long id);

    @Select("""
            SELECT * FROM email_campaigns
             WHERE owner_id = #{ownerId}
             ORDER BY created_at DESC
             LIMIT #{limit} OFFSET #{offset}
            """)
    List<EmailCampaign> findPage(@Param("ownerId") long ownerId,
                                 @Param("limit") int limit,
                                 @Param("offset") long offset);

    @Select("SELECT COUNT(*) FROM email_campaigns WHERE owner_id = #{ownerId}")
    long count(@Param("ownerId") long ownerId);

    @Update("""
            UPDATE email_campaigns
               SET name = #{name}, template_id = #{templateId}, account_id = #{accountId},
                   schedule_at = #{scheduleAt}, updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'DRAFT'
            """)
    int updateDraft(@Param("ownerId") long ownerId,
                    @Param("id") long id,
                    @Param("name") String name,
                    @Param("templateId") Long templateId,
                    @Param("accountId") Long accountId,
                    @Param("scheduleAt") java.time.OffsetDateTime scheduleAt);

    @Update("""
            UPDATE email_campaigns
               SET status = #{status}, approved_at = #{approvedAt}, approved_by = #{approvedBy},
                   updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateApproval(@Param("ownerId") long ownerId,
                       @Param("id") long id,
                       @Param("status") String status,
                       @Param("approvedAt") java.time.OffsetDateTime approvedAt,
                       @Param("approvedBy") Long approvedBy);

    @Update("""
            UPDATE email_campaigns
               SET status = #{status}, updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateStatus(@Param("ownerId") long ownerId,
                      @Param("id") long id,
                      @Param("status") String status);

    /** Campaign 计数回写（Worker 终态时 sent/blocked 计数 +1）。 */
    @Update("""
            UPDATE email_campaigns
               SET sent_count = sent_count + 1, updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int incrementSent(@Param("ownerId") long ownerId, @Param("id") long id);

    @Update("""
            UPDATE email_campaigns
               SET blocked_count = blocked_count + 1, updated_at = now(), version = version + 1
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int incrementBlocked(@Param("ownerId") long ownerId, @Param("id") long id);

    @Insert("""
            INSERT INTO email_campaign_targets
                (id, owner_id, campaign_id, company_id, contact_id, email, status,
                 reason, send_job_id, created_at, updated_at)
            VALUES
                (#{target.id}, #{target.ownerId}, #{target.campaignId}, #{target.companyId},
                 #{target.contactId}, #{target.email}, #{target.status},
                 #{target.blockedReason}, #{target.sendJobId}, now(), now())
            """)
    int insertTarget(@Param("target") EmailCampaignTarget target);

    /**
     * 逐收件人目标。列必须显式列举：库列名是 {@code reason}，实体属性是 {@code blockedReason}
     * （{@code @TableField("reason")} 只对 MyBatis-Plus 内置方法生效，自定义 {@code @Select}
     * 走的是自动映射，{@code reason} 匹配不到 {@code blockedReason}，拦截原因会静默丢成 null）。
     */
    @Select("""
            SELECT id, owner_id, campaign_id, company_id, contact_id, email, status,
                   reason AS blocked_reason, send_job_id, created_at, updated_at
              FROM email_campaign_targets
             WHERE campaign_id = #{campaignId} AND owner_id = #{ownerId}
             ORDER BY id
            """)
    List<EmailCampaignTarget> findTargets(@Param("ownerId") long ownerId,
                                          @Param("campaignId") long campaignId);

    @Select("""
            SELECT status AS status, COUNT(*) AS count
              FROM email_campaign_targets
             WHERE campaign_id = #{campaignId} AND owner_id = #{ownerId}
             GROUP BY status
            """)
    List<EmailCampaignMapper.StatusCount> countTargetsByStatus(@Param("ownerId") long ownerId,
                                                               @Param("campaignId") long campaignId);

    /**
     * 更新 target 状态/原因；{@code sendJobId} 传 null 时**保留**已有作业关联。
     *
     * <p>为什么用 COALESCE：pause/cancel/resume 只想改状态，若这里把 send_job_id 写成 null，
     * target 就丢了作业指针——resume 找不到作业会被当成「无需恢复」，整批被误判 COMPLETED，
     * cancel 也无法联动取消作业。
     */
    @Update("""
            UPDATE email_campaign_targets
               SET status = #{status}, reason = #{blockedReason},
                   send_job_id = COALESCE(#{sendJobId}, send_job_id), updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId}
            """)
    int updateTarget(@Param("ownerId") long ownerId,
                     @Param("id") long id,
                     @Param("status") String status,
                     @Param("blockedReason") String blockedReason,
                     @Param("sendJobId") Long sendJobId);

    /** 暂停态作业被发信前重校验拦截（PAUSED → BLOCKED，保留原因）。 */
    @Update("""
            UPDATE email_campaign_targets
               SET status = 'BLOCKED', reason = #{reason}, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND status = 'PAUSED'
            """)
    int blockPausedTarget(@Param("ownerId") long ownerId,
                          @Param("id") long id,
                          @Param("reason") String reason);

    /** Worker 终态回写：target SENT / BLOCKED。 */
    @Update("""
            UPDATE email_campaign_targets
               SET status = #{status}, updated_at = now()
             WHERE id = #{id} AND owner_id = #{ownerId} AND status IN ('QUEUED', 'SENDING')
            """)
    int finalizeTarget(@Param("ownerId") long ownerId,
                       @Param("id") long id,
                       @Param("status") String status);

    /** Worker 终态回写：按发送作业定位 target（job → target 反向关联）。 */
    @Update("""
            UPDATE email_campaign_targets
               SET status = #{status}, updated_at = now()
             WHERE send_job_id = #{sendJobId} AND owner_id = #{ownerId}
               AND status IN ('QUEUED', 'SENDING')
            """)
    int finalizeTargetBySendJob(@Param("ownerId") long ownerId,
                                @Param("sendJobId") long sendJobId,
                                @Param("status") String status);

    /** 状态计数行。 */
    record StatusCount(String status, long count) {
    }

    /** 未落终态的 target 数（Worker 收尾判据：0 表示批次可置 COMPLETED）。 */
    @Select("""
            SELECT COUNT(*) FROM email_campaign_targets
             WHERE campaign_id = #{campaignId} AND owner_id = #{ownerId}
               AND status NOT IN ('ACCEPTED', 'SENT', 'FAILED', 'UNKNOWN', 'BLOCKED',
                                  'CANCELLED', 'SKIPPED')
            """)
    long countOpenTargets(@Param("ownerId") long ownerId,
                          @Param("campaignId") long campaignId);

    /** Campaign 状态计数（列表页统计卡，一条分组查询）。 */
    @Select("""
            SELECT status AS status, COUNT(*) AS count
              FROM email_campaigns
             WHERE owner_id = #{ownerId}
             GROUP BY status
            """)
    List<EmailCampaignMapper.StatusCount> countByStatusForOwner(@Param("ownerId") long ownerId);

    /** 回填发送作业的 campaign_id（受理时作业先落库，随后补批次归属）。 */
    @Update("""
            UPDATE email_send_jobs
               SET campaign_id = #{campaignId}, updated_at = now(), version = version + 1
             WHERE id = #{jobId} AND owner_id = #{ownerId}
            """)
    int linkCampaign(@Param("ownerId") long ownerId,
                     @Param("jobId") long jobId,
                     @Param("campaignId") long campaignId);
}
