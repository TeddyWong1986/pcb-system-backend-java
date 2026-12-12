package com.pcb.leadintelligence.leadgen.service;

import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.dto.CompanyCreatePayload;
import com.pcb.leadintelligence.crm.service.CompanyService;
import com.pcb.leadintelligence.datacenter.mapper.ImportBatchRowMapper;
import com.pcb.leadintelligence.leadgen.domain.ImportBatch;
import com.pcb.leadintelligence.leadgen.domain.RawRecord;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.ImportBatchRequest;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.ImportBatchView;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.RawImportResult;
import com.pcb.leadintelligence.leadgen.dto.LeadGenDtos.RawRecordView;
import com.pcb.leadintelligence.leadgen.mapper.ImportBatchMapper;
import com.pcb.leadintelligence.leadgen.mapper.RawRecordMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.error.FieldErrorItem;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 原始数据服务（J11，API-07.04／API-08 数据中心）：原始记录读取与导入。
 *
 * <p>采集进程不直接写 CRM：原始记录先落 {@code raw_data}（带来源平台/来源 URL/外部记录 ID/
 * 关键词/采集时间/许可依据），导入动作（人工或批次）才把记录推进 companies——
 * 「原始记录保持可追溯，规范化永不覆盖它」。
 *
 * <p>单条导入幂等五态（契约 §3 数据中心）：
 * <ul>
 *   <li>{@code CREATED}——新公司入库；</li>
 *   <li>{@code LINKED_EXISTING}——域名已存在，关联到已有公司；</li>
 *   <li>{@code SENT_TO_REVIEW}——归一化名称疑似重复，进人工复核队列（similarCompanyId）；</li>
 *   <li>{@code ALREADY_IMPORTED}——已导入过（processing_status=IMPORTED/LINKED）；</li>
 *   <li>{@code ALREADY_IN_REVIEW}——已在复核队列（processing_status=IN_REVIEW）。</li>
 * </ul>
 */
@Service
public class RawDataService {

    private static final Logger log = LoggerFactory.getLogger(RawDataService.class);

    /** 批次类型白名单（与 V9 {@code ck_import_batches_type} 一致）。 */
    private static final Set<String> BATCH_TYPES = Set.of("RAW", "CSV", "EXCEL");

    private final RawRecordMapper rawRecordMapper;
    private final ImportBatchMapper importBatchMapper;
    private final ImportBatchRowMapper importBatchRowMapper;
    private final CompanyService companyService;
    private final AuthenticatedOwner owner;

    public RawDataService(RawRecordMapper rawRecordMapper,
                          ImportBatchMapper importBatchMapper,
                          ImportBatchRowMapper importBatchRowMapper,
                          CompanyService companyService,
                          AuthenticatedOwner owner) {
        this.rawRecordMapper = rawRecordMapper;
        this.importBatchMapper = importBatchMapper;
        this.importBatchRowMapper = importBatchRowMapper;
        this.companyService = companyService;
        this.owner = owner;
    }

    // ------------------------------------------------------------------
    // 读取
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<RawRecordView> list(long ownerId, int page, int size) {
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(0, (page - 1) * limit);
        return rawRecordMapper.findPageByOwner(ownerId, limit, offset).stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public RawRecordView get(long ownerId, long id) {
        RawRecord row = rawRecordMapper.findByOwnerAndId(ownerId, id);
        return row == null ? null : toView(row);
    }

    // ------------------------------------------------------------------
    // 导入（幂等五态）
    // ------------------------------------------------------------------

    /**
     * 单条导入（{@code POST /raw-data/{rawId}/import}）：把原始记录推进 CRM。
     *
     * @param batchId 非空时把成功导入计入批次账本（imported 计数回写，批次页可查回逐行结果）。
     */
    @Transactional
    public RawImportResult importRaw(long ownerId, long rawId, Long batchId) {
        RawRecord row = rawRecordMapper.findByOwnerAndId(ownerId, rawId);
        if (row == null) {
            return null;
        }
        // 已导入 / 已在复核：幂等返回，不重复推进。
        String status = row.getProcessingStatus();
        if ("IMPORTED".equals(status) || "LINKED".equals(status)) {
            log.info("原始记录已导入过（幂等） owner={} rawId={}", ownerId, rawId);
            return new RawImportResult("ALREADY_IMPORTED", row.getCompanyId(), null);
        }
        if ("IN_REVIEW".equals(status) || "REVIEW".equals(status)) {
            log.info("原始记录已在复核队列（幂等） owner={} rawId={}", ownerId, rawId);
            return new RawImportResult("ALREADY_IN_REVIEW", row.getCompanyId(), null);
        }

        CompanyCreatePayload payload = payloadFrom(row);
        // 域名已存在：直接关联已有公司（LINKED_EXISTING），不新建。
        // 事先查询而不是捕获 create 的 DUPLICATE_DOMAIN：create 与本方法同事务，
        // 捕获后继续写会撞上 rollback-only 标记（UnexpectedRollbackException）。
        Long holder = companyService.findDomainHolder(ownerId, payload.getWebsite());
        if (holder != null) {
            row.setProcessingStatus("LINKED");
            row.setCompanyId(holder);
            rawRecordMapper.updateById(row);
            log.info("原始记录关联到已有公司 owner={} rawId={} companyId={}", ownerId, rawId, holder);
            if (batchId != null) {
                recordBatchOutcome(ownerId, batchId, row, "LINKED", holder);
            }
            return new RawImportResult("LINKED_EXISTING", holder, null);
        }
        Long companyId = Long.valueOf(companyService.create(owner, payload).getId());
        row.setProcessingStatus("IMPORTED");
        row.setCompanyId(companyId);
        rawRecordMapper.updateById(row);
        log.info("原始记录已导入 owner={} rawId={} companyId={}", ownerId, rawId, companyId);
        if (batchId != null) {
            recordBatchOutcome(ownerId, batchId, row, "CREATED", companyId);
        }
        return new RawImportResult("CREATED", companyId, null);
    }

    /**
     * 批次账本回写（API-08.04 搜索入口）：行级结果 + 汇总计数。
     *
     * <p>之前这里只把 {@code imported} 加一，批次页看不到 created/linked、也没有逐行明细，
     * 搜索入口与数据中心入口的导入历史口径因此不一致。现在两条入口都写
     * {@code import_batch_rows}，批次详情页能查回每一行。
     */
    private void recordBatchOutcome(long ownerId, long batchId, RawRecord raw, String outcome, Long companyId) {
        importBatchMapper.incrementOutcome(batchId, ownerId, outcome);
        int rowNo = importBatchMapper.nextRowNo(ownerId, batchId);
        String companyName = payloadString(raw.getPayload(), "companyName");
        String label;
        if (companyName != null) {
            label = companyName;
        } else if (raw.getResultId() != null) {
            label = String.valueOf(raw.getResultId());
        } else {
            label = raw.getProvider();
        }
        importBatchRowMapper.insert(com.pcb.leadintelligence.datacenter.util.SnowflakeId.next(),
                ownerId, batchId, rowNo, raw.getId(), label, outcome,
                "CREATED".equals(outcome) ? "已创建公司" : "域名命中已有公司，已关联",
                companyId, null, raw.getPayload(), OffsetDateTime.now());
    }

    /**
     * 疑似重复送审（归一化名称命中已有公司）：不进 companies，进人工复核队列。
     *
     * <p>检测规则与 CompanyService 一致——归一化名称（去标点/大小写/多余空白）命中
     * 已有公司即疑似重复；域名重复走 {@link #importRaw} 的 LINKED_EXISTING 路径。
     */
    @Transactional
    public RawImportResult sendToReview(long ownerId, long rawId) {
        RawRecord row = rawRecordMapper.findByOwnerAndId(ownerId, rawId);
        if (row == null) {
            return null;
        }
        String status = row.getProcessingStatus();
        if ("IMPORTED".equals(status) || "LINKED".equals(status)) {
            return new RawImportResult("ALREADY_IMPORTED", row.getCompanyId(), null);
        }
        if ("IN_REVIEW".equals(status) || "REVIEW".equals(status)) {
            return new RawImportResult("ALREADY_IN_REVIEW", row.getCompanyId(), null);
        }
        String companyName = payloadString(row.getPayload(), "companyName");
        if (companyName == null || companyName.isBlank()) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "原始记录缺少公司名，无法送审");
        }
        String website = payloadString(row.getPayload(), "website");
        boolean domainKnown = website != null && !website.isBlank();
        if (domainKnown) {
            // 域名已知：先走标准导入，域名重复自动关联（LINKED_EXISTING）。
            return importRaw(ownerId, rawId, null);
        }
        // 域名未知：只能靠归一化名称判断疑似重复。
        Long similar = companyService.findNormalizedNameHolder(ownerId, companyName);
        if (similar != null) {
            row.setProcessingStatus("IN_REVIEW");
            row.setCompanyId(similar);
            rawRecordMapper.updateById(row);
            log.info("原始记录疑似重复，进复核队列 owner={} rawId={} similarCompanyId={}",
                    ownerId, rawId, similar);
            return new RawImportResult("SENT_TO_REVIEW", null, similar);
        }
        return importRaw(ownerId, rawId, null);
    }

    // ------------------------------------------------------------------
    // 导入批次
    // ------------------------------------------------------------------

    @Transactional
    public ImportBatchView createBatch(long ownerId, ImportBatchRequest request) {
        ImportBatch batch = new ImportBatch();
        batch.setId(nextId());
        batch.setOwnerId(ownerId);
        batch.setType(requireType(request.type()));
        batch.setLabel(request.label());
        batch.setTotal(request.total() == null ? 0 : request.total());
        batch.setImported(0);
        batch.setCreatedAt(OffsetDateTime.now());
        importBatchMapper.insert(batch);
        log.info("导入批次已受理 owner={} batchId={} type={} total={}", ownerId, batch.getId(),
                batch.getType(), batch.getTotal());
        return toBatchView(batch);
    }

    /**
     * 批次类型受控校验（API-08.04）：V9 的 CHECK 只接受 {@code RAW|CSV|EXCEL}。
     *
     * <p>不在这里做别名映射——搜索入口与数据中心入口都发 {@code RAW}，CSV 文件导入发 {@code CSV}；
     * 旧客户端的 {@code SEARCH_RESULTS}/{@code DATA_CENTER} 一律按 422 拒绝，
     * 而不是让数据库 CHECK 抛成 500。
     */
    private String requireType(String type) {
        if (type == null || type.isBlank()) {
            return "RAW";
        }
        String normalized = type.trim().toUpperCase(Locale.ROOT);
        if (!BATCH_TYPES.contains(normalized)) {
            throw new BusinessException(ErrorKey.VALIDATION_FAILED, "type must be one of " + BATCH_TYPES,
                    ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                            .fieldError("type", FieldErrorItem.INVALID_VALUE,
                                    "type must be one of " + BATCH_TYPES)
                            .build());
        }
        return normalized;
    }

    @Transactional(readOnly = true)
    public List<ImportBatchView> listBatches(long ownerId, int page, int size) {
        int limit = Math.min(Math.max(size, 1), 100);
        int offset = Math.max(0, (page - 1) * limit);
        return importBatchMapper.findPageByOwner(ownerId, limit, offset).stream()
                .map(this::toBatchView)
                .toList();
    }

    @Transactional(readOnly = true)
    public ImportBatchView getBatch(long ownerId, long batchId) {
        ImportBatch batch = importBatchMapper.findByOwnerAndId(ownerId, batchId);
        return batch == null ? null : toBatchView(batch);
    }

    // ------------------------------------------------------------------
    // 视图组装
    // ------------------------------------------------------------------

    private RawRecordView toView(RawRecord row) {
        return new RawRecordView(
                row.getId(),
                row.getResultId(),
                row.getTaskId(),
                row.getSearchId(),
                row.getProvider(),
                row.getSourceType(),
                row.getSourceUrl(),
                row.getProviderRecordId(),
                row.getKeyword(),
                row.getCollectedAt(),
                row.getLicenseBasis(),
                row.getIdempotencyKey(),
                row.getProcessingStatus(),
                row.getPayload());
    }

    private ImportBatchView toBatchView(ImportBatch batch) {
        return new ImportBatchView(
                batch.getId(),
                batch.getType(),
                batch.getLabel(),
                batch.getTotal() == null ? 0 : batch.getTotal(),
                batch.getImported() == null ? 0 : batch.getImported(),
                batch.getCreatedAt(),
                batch.getCreated() == null ? 0 : batch.getCreated(),
                batch.getLinked() == null ? 0 : batch.getLinked(),
                batch.getReview() == null ? 0 : batch.getReview(),
                batch.getSkipped() == null ? 0 : batch.getSkipped(),
                batch.getFailed() == null ? 0 : batch.getFailed(),
                batch.getStatus(),
                batch.getRuleVersion(),
                batch.getFileName(),
                batch.getEntity(),
                batch.getSource(),
                batch.getLicense(),
                batch.getDelimiter(),
                batch.getFinishedAt());
    }

    /** 原始记录 → 公司创建载荷（email 为 null 表示源不提供，不猜测）。 */
    private CompanyCreatePayload payloadFrom(RawRecord row) {
        CompanyCreatePayload payload = new CompanyCreatePayload();
        payload.setCompanyName(payloadString(row.getPayload(), "companyName"));
        payload.setWebsite(payloadString(row.getPayload(), "website"));
        payload.setCountryCode(row.getCountryCode());
        payload.setRegion(payloadString(row.getPayload(), "region"));
        payload.setIndustry(payloadString(row.getPayload(), "industry"));
        payload.setCompanyType(payloadString(row.getPayload(), "companyType"));
        payload.setEmail(payloadString(row.getPayload(), "email"));
        payload.setSource(row.getSourceType() == null ? "MANUAL" : row.getSourceType().toUpperCase());
        payload.setSourceNote(row.getProvider());
        return payload;
    }

    private static String payloadString(String payload, String field) {
        if (payload == null || payload.isBlank()) {
            return null;
        }
        try {
            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.JsonNode node = mapper.readTree(payload);
            com.fasterxml.jackson.databind.JsonNode value = node.get(field);
            return value == null || value.isNull() ? null : value.asText();
        } catch (Exception e) {
            return null;
        }
    }

    private static long nextId() {
        return UUID.randomUUID().getMostSignificantBits() & Long.MAX_VALUE;
    }
}
