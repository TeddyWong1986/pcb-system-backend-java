package com.pcb.leadintelligence.ai.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.pcb.leadintelligence.ai.domain.AiRun;
import com.pcb.leadintelligence.ai.mapper.AiRunMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI 运行台账与每日额度（J21 API-15.01/15.02）。
 *
 * <p>台账写入使用**独立事务**（{@code REQUIRES_NEW}）：供应商失败时调用方通常会抛异常回滚业务事务，
 * 若台账跟随回滚，「为什么没结果」就永久丢失了。失败行必须留下请求 ID、错误键和耗时。
 *
 * <p>额度按尝试次数计（含失败）：重试也要占额度，否则一次坏配置可以无限打供应商。
 */
@Service
public class AiRunService {

    private static final Logger log = LoggerFactory.getLogger(AiRunService.class);

    private final AiRunMapper runMapper;
    private final TransactionTemplate requiresNew;

    public AiRunService(AiRunMapper runMapper, PlatformTransactionManager transactionManager) {
        this.runMapper = runMapper;
        this.requiresNew = new TransactionTemplate(transactionManager);
        this.requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 额度检查：超出即 429，并在 details 里给出额度与已用次数（供 UI 显示原因）。 */
    public void assertQuota(Long ownerId, String timeZone, int maxDailyRuns) {
        long used = runMapper.countToday(ownerId, timeZone);
        if (used >= maxDailyRuns) {
            throw new BusinessException(ErrorKey.RATE_LIMITED,
                    "The daily AI run limit (" + maxDailyRuns + ") has been reached.",
                    ErrorDetails.builder(ErrorKey.RATE_LIMITED.name())
                            .put("scope", "AI_DAILY_RUNS")
                            .put("limit", maxDailyRuns)
                            .put("used", used)
                            .put("retryAfterSeconds", secondsUntilNextDay(timeZone))
                            .put("timeZone", timeZone)
                            .build());
        }
    }

    public long runsToday(Long ownerId, String timeZone) {
        return runMapper.countToday(ownerId, timeZone);
    }

    /** 开始一次运行：先落 RUNNING，再调供应商。 */
    public AiRun start(Long ownerId, String requestId, String type, Long companyId, String companyName,
                       String model, String promptVersion, List<String> sharedFields) {
        AiRun run = new AiRun();
        run.setId(IdWorker.getId());
        run.setRunRef(runMapper.nextRunRef());
        run.setOwnerId(ownerId);
        run.setRequestId(requestId);
        run.setType(type);
        run.setStatus("RUNNING");
        run.setCompanyId(companyId);
        run.setCompanyName(companyName);
        run.setModel(model);
        run.setPromptVersion(promptVersion);
        run.setSharedFields(toJsonArray(sharedFields));
        run.setStartedAt(OffsetDateTime.now(ZoneOffset.UTC));
        requiresNew.executeWithoutResult(status -> runMapper.insertRun(run));
        log.info("AI 运行开始 owner={} run={} type={} requestId={}", ownerId, run.getRunRef(), type, requestId);
        return run;
    }

    /** 成功收尾：与分析/草稿写入同一个业务事务提交（结果与台账不会一半一半）。 */
    public void complete(AiRun run, String summary, String payloadJson) {
        long duration = Duration.between(run.getStartedAt(), OffsetDateTime.now(ZoneOffset.UTC)).toMillis();
        runMapper.completeRun(run.getId(), summary, payloadJson, OffsetDateTime.now(ZoneOffset.UTC), duration);
        run.setStatus("COMPLETED");
        run.setDurationMs(duration);
    }

    /** 失败收尾：独立事务，业务事务回滚也不影响失败证据。 */
    public void fail(AiRun run, ErrorKey errorKey, String message, Map<String, Object> extra) {
        long duration = Duration.between(run.getStartedAt(), OffsetDateTime.now(ZoneOffset.UTC)).toMillis();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("errorKey", errorKey.name());
        payload.put("message", message);
        if (extra != null) {
            payload.putAll(extra);
        }
        requiresNew.executeWithoutResult(status -> runMapper.failRun(run.getId(), errorKey.name(),
                truncate(message, 900), OffsetDateTime.now(ZoneOffset.UTC), duration));
        run.setStatus("FAILED");
        run.setErrorKey(errorKey.name());
        run.setDurationMs(duration);
        log.warn("AI 运行失败 owner={} run={} type={} errorKey={} durationMs={}",
                run.getOwnerId(), run.getRunRef(), run.getType(), errorKey, duration);
    }

    private static String toJsonArray(List<String> fields) {
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append('"').append(fields.get(i).replace("\"", "\\\"")).append('"');
        }
        return builder.append(']').toString();
    }

    /** 距离 Owner 本地零点还有多久（秒），用于 429 的 Retry-After。 */
    private static int secondsUntilNextDay(String timeZone) {
        try {
            java.time.ZoneId zone = java.time.ZoneId.of(timeZone);
            OffsetDateTime now = OffsetDateTime.now(zone);
            OffsetDateTime nextDay = now.toLocalDate().plusDays(1).atStartOfDay().atZone(zone).toOffsetDateTime();
            return (int) Math.max(60, Duration.between(now, nextDay).toSeconds());
        } catch (Exception ex) {
            return 3600;
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
