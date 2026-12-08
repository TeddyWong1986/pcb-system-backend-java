package com.pcb.leadintelligence.auth.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

/**
 * 已用过的 refresh 摘要留档。
 *
 * <p>存在的唯一目的：识别「重放」。会话表只保留当前与上一枚摘要，攻击者若能连续轮换两次再回头
 * 用第一枚，就查不出异常；留档后任何用过的摘要再次出现都是确定性证据，可以直接撤销整条会话。
 *
 * <p>行随会话级联删除，因此不会无限增长。
 */
@TableName("auth_refresh_history")
public class AuthRefreshHistory {

    @TableId(type = IdType.INPUT)
    private String digest;

    private String sessionId;

    private OffsetDateTime usedAt;

    public String getDigest() {
        return digest;
    }

    public void setDigest(String digest) {
        this.digest = digest;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public OffsetDateTime getUsedAt() {
        return usedAt;
    }

    public void setUsedAt(OffsetDateTime usedAt) {
        this.usedAt = usedAt;
    }
}
