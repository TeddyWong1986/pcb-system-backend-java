package com.pcb.leadintelligence.crm.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pcb.leadintelligence.auth.security.AuthenticatedOwner;
import com.pcb.leadintelligence.crm.domain.Contact;
import com.pcb.leadintelligence.crm.domain.ContactEnums;
import com.pcb.leadintelligence.crm.domain.ContactImportBatch;
import com.pcb.leadintelligence.crm.dto.ContactArchiveResultDto;
import com.pcb.leadintelligence.crm.dto.ContactCreatePayload;
import com.pcb.leadintelligence.crm.dto.ContactFieldChangeDto;
import com.pcb.leadintelligence.crm.dto.ContactImportIssueDto;
import com.pcb.leadintelligence.crm.dto.ContactImportPayload;
import com.pcb.leadintelligence.crm.dto.ContactImportPreviewDto;
import com.pcb.leadintelligence.crm.dto.ContactImportResultDto;
import com.pcb.leadintelligence.crm.dto.ContactImportSampleDto;
import com.pcb.leadintelligence.crm.dto.ContactListQuery;
import com.pcb.leadintelligence.crm.dto.ContactRowDto;
import com.pcb.leadintelligence.crm.dto.ContactStatsDto;
import com.pcb.leadintelligence.crm.dto.ContactUpdatePayload;
import com.pcb.leadintelligence.crm.dto.ContactWriteResultDto;
import com.pcb.leadintelligence.crm.mapper.AuditEventMapper;
import com.pcb.leadintelligence.crm.mapper.ContactImportBatchMapper;
import com.pcb.leadintelligence.crm.mapper.ContactMapper;
import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import com.pcb.leadintelligence.platform.persistence.IdempotencyKey;
import com.pcb.leadintelligence.platform.persistence.IdempotentWriter;
import com.pcb.leadintelligence.platform.persistence.entity.Company;
import com.pcb.leadintelligence.platform.persistence.mapper.CompanyMapper;
import com.pcb.leadintelligence.platform.web.ErrorDetails;
import com.pcb.leadintelligence.platform.web.PageRequest;
import com.pcb.leadintelligence.platform.web.PageResult;
import com.pcb.leadintelligence.platform.web.SortWhitelist;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 联系人服务（任务 J07，API-06.01～06.03）。
 *
 * <p>查询预算：列表一次请求最多 4 条业务 SELECT（分页行 + 统计聚合 + 归档计数 + 归属校验），
 * 与行数无关——公司名与跨公司同邮箱都在同一条 SELECT 里用 JOIN/子查询算出，不按行发查询。
 *
 * <p>联系资格（{@code contactability}）只由后端计算，判定顺序与 {@code ContactEnums} 一致；
 * 客户端提交的值一律忽略，避免前端与后端出现两套口径。
 *
 * <p>并发：更新走 {@code version} 条件 UPDATE，归档/恢复只对匹配状态生效，
 * 唯一约束冲突（同公司同邮箱）在 Service 内翻译成 409，不让 {@code DataIntegrityViolationException}
 * 冒到全局处理器变成 500。
 */
@Service
public class ContactService {

    private static final Logger log = LoggerFactory.getLogger(ContactService.class);

    private static final SortWhitelist SORT_WHITELIST =
            SortWhitelist.of("fullName", ContactEnums.SORT_FIELDS.toArray(new String[0]));

    /** 单次批量导入的行数上限：超过说明调用方在做全表迁移，应分批。 */
    private static final int MAX_IMPORT_ROWS = 5000;

    /** 预检样例最多回 5 行（前端只展示前几行做确认）。 */
    private static final int SAMPLE_LIMIT = 5;

    /** 幂等操作标识（与其它写入区分同一客户端 key 的作用域）。 */
    private static final String IMPORT_OPERATION = "contacts.batch-import";

    private final ContactMapper contactMapper;
    private final CompanyMapper companyMapper;
    private final AuditEventMapper auditEventMapper;
    private final ContactImportBatchMapper importBatchMapper;
    private final IdempotentWriter idempotentWriter;
    private final ObjectMapper objectMapper;

    public ContactService(ContactMapper contactMapper, CompanyMapper companyMapper,
                          AuditEventMapper auditEventMapper, ContactImportBatchMapper importBatchMapper,
                          IdempotentWriter idempotentWriter, ObjectMapper objectMapper) {
        this.contactMapper = contactMapper;
        this.companyMapper = companyMapper;
        this.auditEventMapper = auditEventMapper;
        this.importBatchMapper = importBatchMapper;
        this.idempotentWriter = idempotentWriter;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ 列表

    /** {@code GET /api/v1/contacts}：筛选/排序/分页 + stats 冻结口径。 */
    @Transactional(readOnly = true)
    public PageResult<ContactRowDto> list(AuthenticatedOwner owner, ContactListQuery query) {
        SortWhitelist.Sort sort = SORT_WHITELIST.parse(blankToNull(query.getSort()));
        PageRequest page = PageRequest.of(query.getPage(), query.getSize(), sort);
        Filter filter = Filter.of(query);
        List<Contact> rows = contactMapper.pageRows(owner.requireOwnerId(), filter.archivedFilter,
                filter.companyId, filter.keyword, filter.jobTitle, filter.jobTitleOther, filter.status,
                filter.source, filter.contactability, orderBy(sort), page.size(), (int) page.offset());
        // stats 口径固定为「未归档联系人按资格分桶 + archived 单列」，
        // 因此即使列表按 contactability=ARCHIVED 过滤，统计仍只统计未归档集合。
        ContactMapper.ContactAggregate aggregate = contactMapper.aggregateStats(owner.requireOwnerId(),
                Boolean.FALSE, filter.companyId, filter.keyword, filter.jobTitle,
                filter.jobTitleOther, filter.status, filter.source, null);
        ContactStatsDto stats = toStatsDto(aggregate, contactMapper.countArchived(owner.requireOwnerId()));
        List<ContactRowDto> records = rows.stream().map(ContactRowDto::from).toList();
        return PageResult.withStats(records, stats.getTotal(), page, stats);
    }

    /** {@code GET /api/v1/companies/{id}/contacts}：单公司联系人，无 stats；父公司不存在 404。 */
    @Transactional(readOnly = true)
    public PageResult<ContactRowDto> listByCompany(AuthenticatedOwner owner, String companyId,
                                                   Integer pageNumber, Integer size, String archived) {
        Company company = requireCompany(owner, companyId);
        PageRequest page = PageRequest.of(pageNumber, size, SORT_WHITELIST.parse("fullName,asc"));
        Boolean archivedFilter = archivedFilter(archived);
        List<Contact> rows = contactMapper.pageRows(owner.requireOwnerId(), archivedFilter,
                company.getId(), null, null, false, null, null, null,
                "ORDER BY ct.full_name ASC, ct.id ASC", page.size(), (int) page.offset());
        ContactMapper.ContactAggregate aggregate = contactMapper.aggregateStats(owner.requireOwnerId(),
                archivedFilter, company.getId(), null, null, false, null, null, null);
        List<ContactRowDto> records = rows.stream().map(ContactRowDto::from).toList();
        return PageResult.of(records, aggregate == null ? records.size() : aggregate.getTotal(), page);
    }

    // ------------------------------------------------------------------ 详情

    @Transactional(readOnly = true)
    public ContactRowDto detail(AuthenticatedOwner owner, String contactId) {
        return ContactRowDto.from(requireContact(owner, contactId));
    }

    // ------------------------------------------------------------------ 创建

    /** {@code POST /api/v1/contacts}：201；同公司同邮箱 409 DUPLICATE_CONTACT_EMAIL。 */
    @Transactional
    public ContactWriteResultDto create(AuthenticatedOwner owner, ContactCreatePayload payload) {
        if (payload == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("companyId", "REQUIRED", "companyId is required").build(),
                    "companyId is required");
        }
        payload.requireValidEnums();
        Company company = requireCompany(owner, payload.getCompanyId());
        if (company.getArchivedAt() != null) {
            throw new BusinessException(ErrorKey.COMPANY_ARCHIVED, "The company is archived.");
        }
        String fullName = resolveFullName(payload.getFullName(), payload.getFirstName(), payload.getLastName());
        String email = normalizeEmail(payload.getEmail());
        validateEmail(email);
        validateLinkedin(payload.getLinkedinUrl());
        validateManualEmailStatus(payload.getEmailStatus());
        ensureEmailAvailable(owner, company.getId(), email, null);

        Contact contact = new Contact();
        contact.setOwnerId(owner.requireOwnerId());
        contact.setCompanyId(company.getId());
        contact.setFullName(fullName);
        contact.setFirstName(trimToNull(payload.getFirstName()));
        contact.setLastName(trimToNull(payload.getLastName()));
        contact.setJobTitle(trimToNull(payload.getJobTitle()));
        contact.setDepartment(trimToNull(payload.getDepartment()));
        contact.setEmail(email);
        contact.setEmailStatus(email == null ? null : defaultEmailStatus(payload.getEmailStatus()));
        contact.setPhone(trimToNull(payload.getPhone()));
        contact.setLinkedinUrl(trimToNull(payload.getLinkedinUrl()));
        contact.setCountry(trimToNull(payload.getCountry()) == null
                ? company.getCountryCode() : payload.getCountry().trim());
        contact.setSource(payload.getSource());
        contact.setSourceUrl(trimToNull(payload.getSourceUrl()));
        contact.setVersion(1L);
        try {
            contactMapper.insert(contact);
        } catch (DataIntegrityViolationException ex) {
            // 并发兜底：另一个请求刚插入同公司同邮箱，翻译成契约要求的 409。
            throw duplicateEmail(owner, company.getId(), email, null);
        }
        Contact saved = requireContact(owner, String.valueOf(contact.getId()));
        audit(owner, saved.getId(), "contact.created", null, saved);
        log.info("contact created id={} company={} owner={}", saved.getId(), company.getId(),
                owner.requireOwnerId());
        List<String> warnings = crossCompanyWarnings(owner, company.getId(), email);
        return new ContactWriteResultDto(ContactRowDto.from(saved), List.of(), warnings);
    }

    // ------------------------------------------------------------------ 更新

    /** {@code PUT /api/v1/contacts/{id}}：部分字段 + 乐观锁；changes 只含真实变化。 */
    @Transactional
    public ContactWriteResultDto update(AuthenticatedOwner owner, String contactId,
                                        ContactUpdatePayload payload) {
        Long version = payload == null ? null : payload.getVersion();
        if (version == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("version", "VERSION_REQUIRED", "version is required").build(),
                    "version is required");
        }
        Contact contact = requireContact(owner, contactId);
        if (contact.getArchivedAt() != null) {
            throw new BusinessException(ErrorKey.CONTACT_ARCHIVED, "The contact is archived.");
        }
        Map<String, Object> before = captureBefore(contact);
        applyPatch(contact, payload.getFields());
        String email = normalizeEmail(contact.getEmail());
        contact.setEmail(email);
        validateEmail(email);
        validateLinkedin(contact.getLinkedinUrl());
        validateManualEmailStatus(contact.getEmailStatus());
        if (email != null) {
            ensureEmailAvailable(owner, contact.getCompanyId(), email, contact.getId());
        }
        String updates = buildUpdates(contact);
        if (!updates.isEmpty()) {
            int affected = contactMapper.updateWithVersion(updates, contact.getId(),
                    owner.requireOwnerId(), version);
            if (affected == 0) {
                Contact current = contactMapper.findById(owner.requireOwnerId(), contact.getId());
                if (current != null && current.getArchivedAt() != null) {
                    throw new BusinessException(ErrorKey.CONTACT_ARCHIVED, "The contact is archived.");
                }
                throw new BusinessException(ErrorKey.STALE_VERSION, "Contact version is stale",
                        ErrorDetails.builder("STALE_VERSION")
                                .put("currentVersion", current == null ? version : current.getVersion())
                                .build());
            }
        }
        Contact updated = requireContact(owner, contactId);
        List<ContactFieldChangeDto> changes = changesOf(before, updated);
        audit(owner, updated.getId(), "contact.updated", before, updated);
        List<String> warnings = crossCompanyWarnings(owner, updated.getCompanyId(), updated.getEmail());
        return new ContactWriteResultDto(ContactRowDto.from(updated), changes, warnings);
    }

    // ------------------------------------------------------------------ 归档 / 恢复

    /** {@code DELETE /api/v1/contacts/{id}}：置归档标记；重复归档 409 STATE_CONFLICT。 */
    @Transactional
    public ContactArchiveResultDto archive(AuthenticatedOwner owner, String contactId) {
        Contact contact = requireContact(owner, contactId);
        int affected = contactMapper.archive(contact.getId(), owner.requireOwnerId(), null,
                String.valueOf(owner.requireUserId()));
        if (affected == 0) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "Contact is not active and cannot be archived");
        }
        Contact archived = requireContact(owner, contactId);
        audit(owner, archived.getId(), "contact.archived", null, archived);
        log.info("contact archived id={} owner={}", contactId, owner.requireOwnerId());
        return new ContactArchiveResultDto(String.valueOf(archived.getId()), 0);
    }

    /** {@code POST /api/v1/contacts/{id}/restore}：未归档时恢复 409 STATE_CONFLICT。 */
    @Transactional
    public ContactRowDto restore(AuthenticatedOwner owner, String contactId) {
        Contact contact = requireContact(owner, contactId);
        if (contact.getArchivedAt() == null) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "Contact is not archived and cannot be restored");
        }
        int affected = contactMapper.restore(contact.getId(), owner.requireOwnerId());
        if (affected == 0) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT, "Contact cannot be restored");
        }
        Contact restored = requireContact(owner, contactId);
        audit(owner, restored.getId(), "contact.restored", null, restored);
        log.info("contact restored id={} owner={}", contactId, owner.requireOwnerId());
        return ContactRowDto.from(restored);
    }

    // ------------------------------------------------------------------ CSV 预检

    /** {@code POST /api/v1/contacts/import-preview}：逐行校验，不写库。 */
    @Transactional(readOnly = true)
    public ContactImportPreviewDto preview(AuthenticatedOwner owner, ContactImportPayload payload) {
        requireImportPayload(payload);
        List<Map<String, String>> rows = payload.normalizedRows();
        List<ContactImportIssueDto> issues = new ArrayList<>();
        List<ContactImportSampleDto> samples = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int create = 0;
        for (int index = 0; index < rows.size(); index++) {
            // 冻结语义：数据行行号从 2 起（表头占第 1 行），错误定位用该行号。
            int rowNumber = index + 2;
            Map<String, String> row = rows.get(index);
            RowValidation validation = validateRow(owner, row, rowNumber);
            if (validation.valid()) {
                create++;
                if (samples.size() < SAMPLE_LIMIT) {
                    samples.add(new ContactImportSampleDto(rowNumber, validation.fullName,
                            validation.companyName, validation.email, validation.jobTitle));
                }
            } else {
                issues.add(new ContactImportIssueDto(rowNumber, validation.message));
            }
            if (validation.warning != null && !warnings.contains(validation.warning)) {
                warnings.add(validation.warning);
            }
        }
        if (rows.isEmpty()) {
            warnings.add("No data rows were submitted.");
        }
        return new ContactImportPreviewDto(rows.size(), create, issues, warnings, samples);
    }

    // ------------------------------------------------------------------ 批量导入

    /**
     * {@code POST /api/v1/contacts/batch-import}：M1 唯一幂等操作（D-M1-21）。
     *
     * <p>幂等键取 {@code Idempotency-Key} 请求头，缺省回落到 {@code body.idempotencyKey}；
     * 同键同体返回首次结果并标 {@code replayed:true}，同键异体 409 IDEMPOTENCY_CONFLICT。
     *
     * <p><b>不加 {@code @Transactional}：</b>{@link IdempotentWriter} 需要「先独立提交
     * IN_PROGRESS 认领、再在另一事务里写业务数据并结算」。如果这里开外层事务，
     * 认领会并入外层而对外不可见，并发同键请求就会互相阻塞而不是立刻得到
     * {@code IDEMPOTENCY_IN_PROGRESS}（API-CONTRACT §6 的并发语义）。
     */
    public ContactImportResultDto batchImport(AuthenticatedOwner owner, String idempotencyHeader,
                                              ContactImportPayload payload) {
        requireImportPayload(payload);
        String key = firstNonBlank(idempotencyHeader, payload.getIdempotencyKey());
        if (key == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("Idempotency-Key", "REQUIRED", "Idempotency-Key is required")
                    .build(), "Idempotency-Key is required");
        }
        String body = canonicalBody(payload);
        IdempotencyKey scope = new IdempotencyKey(owner.requireOwnerId(), IMPORT_OPERATION, key);
        // 重放判定：调用前该幂等键已有批次，且返回的正是那一批，说明本次没有新建数据。
        ContactImportBatch existing = importBatchMapper.findByIdempotencyKey(owner.requireOwnerId(), key);
        ContactImportResultDto result = idempotentWriter.execute(scope, "POST",
                "/api/v1/contacts/batch-import", body, ContactImportResultDto.class,
                () -> importRows(owner, payload, key));
        if (existing != null && String.valueOf(existing.getId()).equals(result.getId())) {
            return result.asReplay();
        }
        return result;
    }

    /** 实际导入：逐行校验后落库，并写入批次记录（幂等层负责重放）。 */
    private ContactImportResultDto importRows(AuthenticatedOwner owner, ContactImportPayload payload,
                                              String idempotencyKey) {
        List<Map<String, String>> rows = payload.normalizedRows();
        int created = 0;
        int failed = 0;
        for (int index = 0; index < rows.size(); index++) {
            // 与预览同口径：数据行行号从 2 起（表头占第 1 行）。
            RowValidation validation = validateRow(owner, rows.get(index), index + 2);
            if (!validation.valid()) {
                failed++;
                continue;
            }
            Contact contact = new Contact();
            contact.setOwnerId(owner.requireOwnerId());
            contact.setCompanyId(validation.companyId);
            contact.setFullName(validation.fullName);
            contact.setFirstName(validation.firstName);
            contact.setLastName(validation.lastName);
            contact.setEmail(validation.email);
            contact.setEmailStatus(validation.email == null ? null : "UNVERIFIED");
            contact.setJobTitle(validation.jobTitle);
            contact.setDepartment(validation.department);
            contact.setPhone(validation.phone);
            contact.setCountry(validation.country);
            contact.setSource(payload.getSource());
            contact.setSourceUrl(payload.getFileName());
            contact.setVersion(1L);
            try {
                contactMapper.insert(contact);
                created++;
            } catch (DataIntegrityViolationException ex) {
                // 同公司同邮箱在批次内重复：算失败行，不中断整批（契约要求分行结果）。
                failed++;
            }
        }
        String status = failed == 0 ? "COMPLETED" : (created == 0 ? "FAILED" : "PARTIAL_SUCCESS");
        ContactImportBatch batch = new ContactImportBatch();
        batch.setId(IdWorker.getId());
        batch.setOwnerId(owner.requireOwnerId());
        batch.setFileName(payload.getFileName());
        batch.setSource(payload.getSource());
        batch.setLicense(payload.getLicense());
        batch.setTotalRows(rows.size());
        batch.setCreatedRows(created);
        batch.setFailedRows(failed);
        batch.setStatus(status);
        batch.setIdempotencyKey(idempotencyKey);
        batch.setCreatedAt(java.time.OffsetDateTime.now());
        batch.setCompletedAt(java.time.OffsetDateTime.now());
        importBatchMapper.insert(batch);
        String batchId = String.valueOf(batch.getId());
        audit(owner, batch.getId(), "contact.imported", null,
                Map.of("fileName", payload.getFileName(), "created", created, "failed", failed));
        log.info("contact import batch={} created={} failed={} owner={}", batchId, created, failed,
                owner.requireOwnerId());
        return new ContactImportResultDto(batchId, created, failed, status, Boolean.FALSE);
    }

    // ------------------------------------------------------------------ 行校验

    /** 单行校验结果：合法时携带落库所需的规范化字段。 */
    private static final class RowValidation {
        private final boolean valid;
        private final String message;
        private final String warning;
        private final Long companyId;
        private final String companyName;
        private final String fullName;
        private final String firstName;
        private final String lastName;
        private final String email;
        private final String jobTitle;
        private final String department;
        private final String phone;
        private final String country;

        private RowValidation(boolean valid, String message, String warning, Long companyId,
                              String companyName, String fullName, String firstName, String lastName,
                              String email, String jobTitle, String department, String phone,
                              String country) {
            this.valid = valid;
            this.message = message;
            this.warning = warning;
            this.companyId = companyId;
            this.companyName = companyName;
            this.fullName = fullName;
            this.firstName = firstName;
            this.lastName = lastName;
            this.email = email;
            this.jobTitle = jobTitle;
            this.department = department;
            this.phone = phone;
            this.country = country;
        }

        static RowValidation invalid(String message) {
            return new RowValidation(false, message, null, null, null, null, null, null, null,
                    null, null, null, null);
        }

        boolean valid() {
            return valid;
        }
    }

    /**
     * 逐行校验（M1-CONTRACT-FREEZE §4.3 CSV 冻结语义）：
     * 只按域名精确匹配已有公司，绝不按名称匹配、绝不隐式建公司；公式样值判该列非法。
     */
    private RowValidation validateRow(AuthenticatedOwner owner, Map<String, String> row, int rowNumber) {
        String domain = normalizeDomain(cell(row, "company_domain"));
        String fullName = cell(row, "full_name");
        String firstName = cell(row, "first_name");
        String lastName = cell(row, "last_name");
        String email = cell(row, "email");
        String jobTitle = cell(row, "job_title");
        String department = cell(row, "department");
        String phone = cell(row, "phone");

        for (Map.Entry<String, String> entry : row.entrySet()) {
            if (entry.getValue() != null && ContactEnums.isFormulaLike(entry.getValue())) {
                return RowValidation.invalid("Formula-like value in column \"" + entry.getKey() + "\"");
            }
        }
        if (domain == null) {
            return RowValidation.invalid("company_domain is required");
        }
        Long companyId = contactMapper.findActiveCompanyByDomain(owner.requireOwnerId(), domain);
        if (companyId == null) {
            return RowValidation.invalid("No active company with domain \"" + domain + "\"");
        }
        String resolvedName;
        try {
            resolvedName = resolveFullName(fullName, firstName, lastName);
        } catch (BusinessException ex) {
            return RowValidation.invalid("full_name is required");
        }
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail != null && !ContactEnums.isValidEmail(normalizedEmail)) {
            return RowValidation.invalid("email is not a valid address");
        }
        if (normalizedEmail != null
                && contactMapper.findEmailHolder(owner.requireOwnerId(), companyId, normalizedEmail, null) != null) {
            return RowValidation.invalid("A contact with this email already exists in the company");
        }
        Company company = companyMapper.findById(owner.requireOwnerId(), companyId);
        String country = company == null ? null : company.getCountryCode();
        String warning = null;
        if (normalizedEmail != null && !contactMapper.findCrossCompanyIds(owner.requireOwnerId(),
                companyId, normalizedEmail).isEmpty()) {
            warning = "Email also appears in another company (row " + rowNumber + ")";
        }
        return new RowValidation(true, null, warning, companyId,
                company == null ? null : company.getCompanyName(), resolvedName,
                trimToNull(firstName), trimToNull(lastName), normalizedEmail,
                trimToNull(jobTitle), trimToNull(department), trimToNull(phone), country);
    }

    /** 取单元格：null/空白归一为 null；空白不参与必填判断。 */
    private String cell(Map<String, String> row, String column) {
        return trimToNull(row.get(column));
    }

    // ------------------------------------------------------------------ 校验辅助

    private void requireImportPayload(ContactImportPayload payload) {
        if (payload == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("fileName", "REQUIRED", "fileName is required").build(),
                    "fileName is required");
        }
        if (trimToNull(payload.getSource()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("source", "REQUIRED", "source is required").build(), "source is required");
        }
        if (!ContactEnums.ContactSource.names().contains(payload.getSource())) {
            throw ContactCreatePayload.invalidEnum("source", ContactEnums.ContactSource.names());
        }
        if (trimToNull(payload.getLicense()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("license", "REQUIRED", "license is required").build(), "license is required");
        }
        if (trimToNull(payload.getFileName()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("fileName", "REQUIRED", "fileName is required").build(), "fileName is required");
        }
        if (payload.getRows().size() > MAX_IMPORT_ROWS) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("rows", "OUT_OF_RANGE",
                            "rows must not exceed " + MAX_IMPORT_ROWS + " per request").build(),
                    "rows must not exceed " + MAX_IMPORT_ROWS + " per request");
        }
    }

    /** 姓名：fullName 优先；否则 first + last；两者皆空 422 fieldErrors.fullName。 */
    private String resolveFullName(String fullName, String firstName, String lastName) {
        String trimmed = trimToNull(fullName);
        if (trimmed != null) {
            return trimmed;
        }
        String first = trimToNull(firstName);
        String last = trimToNull(lastName);
        if (first == null && last == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("fullName", "REQUIRED",
                            "fullName or firstName/lastName is required").build(),
                    "fullName or firstName/lastName is required");
        }
        return ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
    }

    private void validateEmail(String email) {
        if (email != null && !ContactEnums.isValidEmail(email)) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("email", "INVALID_FORMAT", "email is not a valid address").build(),
                    "email is not a valid address");
        }
    }

    private void validateLinkedin(String url) {
        if (url != null && !ContactEnums.isValidLinkedinUrl(url)) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("linkedinUrl", "INVALID_FORMAT",
                            "linkedinUrl must start with https://www.linkedin.com/in/ or /company/").build(),
                    "linkedinUrl must be a LinkedIn profile or company URL");
        }
    }

    /** 手工只能写 VALID/UNVERIFIED/INVALID；BOUNCED/UNSUBSCRIBED 由投递回执推导，手写 409。 */
    private void validateManualEmailStatus(String emailStatus) {
        if (emailStatus == null) {
            return;
        }
        if (!ContactEnums.EmailVerificationStatus.names().contains(emailStatus)) {
            throw ContactCreatePayload.invalidEnum("emailStatus", ContactEnums.EmailVerificationStatus.names());
        }
        if (!ContactEnums.EmailVerificationStatus.MANUAL_WRITABLE.contains(emailStatus)) {
            throw new BusinessException(ErrorKey.STATE_CONFLICT,
                    "emailStatus " + emailStatus + " can only be derived from delivery events");
        }
    }

    private String defaultEmailStatus(String requested) {
        return requested == null ? "UNVERIFIED" : requested;
    }

    /** 同公司同邮箱唯一（忽略归档行）；命中返回 409，details.contactId 指向占用者。 */
    private void ensureEmailAvailable(AuthenticatedOwner owner, Long companyId, String email, Long excludeId) {
        if (email == null) {
            return;
        }
        Long holder = contactMapper.findEmailHolder(owner.requireOwnerId(), companyId, email, excludeId);
        if (holder != null) {
            throw duplicateEmail(owner, companyId, email, excludeId);
        }
    }

    private BusinessException duplicateEmail(AuthenticatedOwner owner, Long companyId, String email,
                                             Long excludeId) {
        Long holder = contactMapper.findEmailHolder(owner.requireOwnerId(), companyId, email, excludeId);
        ErrorDetails.Builder builder = ErrorDetails.builder("DUPLICATE_CONTACT_EMAIL");
        if (holder != null) {
            builder.put("contactId", String.valueOf(holder));
        }
        return new BusinessException(ErrorKey.DUPLICATE_CONTACT_EMAIL,
                "A contact with this email already exists in the company.", builder.build());
    }

    /** 跨公司同邮箱只提示不阻断（D-M1-22）。 */
    private List<String> crossCompanyWarnings(AuthenticatedOwner owner, Long companyId, String email) {
        if (email == null) {
            return List.of();
        }
        List<Long> others = contactMapper.findCrossCompanyIds(owner.requireOwnerId(), companyId, email);
        if (others.isEmpty()) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>();
        warnings.add("This email also appears on " + others.size() + " other company contact(s).");
        return warnings;
    }

    // ------------------------------------------------------------------ 更新辅助

    private void applyPatch(Contact contact, Map<String, Object> fields) {
        if (fields == null || fields.isEmpty()) {
            return;
        }
        if (fields.containsKey("fullName")) {
            contact.setFullName(trimToNull(stringValue(fields.get("fullName"))));
        }
        if (fields.containsKey("firstName")) {
            contact.setFirstName(trimToNull(stringValue(fields.get("firstName"))));
        }
        if (fields.containsKey("lastName")) {
            contact.setLastName(trimToNull(stringValue(fields.get("lastName"))));
        }
        if (fields.containsKey("jobTitle")) {
            contact.setJobTitle(trimToNull(stringValue(fields.get("jobTitle"))));
        }
        if (fields.containsKey("department")) {
            contact.setDepartment(trimToNull(stringValue(fields.get("department"))));
        }
        if (fields.containsKey("email")) {
            contact.setEmail(trimToNull(stringValue(fields.get("email"))));
        }
        if (fields.containsKey("emailStatus")) {
            contact.setEmailStatus(trimToNull(stringValue(fields.get("emailStatus"))));
        }
        if (fields.containsKey("phone")) {
            contact.setPhone(trimToNull(stringValue(fields.get("phone"))));
        }
        if (fields.containsKey("linkedinUrl")) {
            contact.setLinkedinUrl(trimToNull(stringValue(fields.get("linkedinUrl"))));
        }
        if (fields.containsKey("country")) {
            contact.setCountry(trimToNull(stringValue(fields.get("country"))));
        }
        if (fields.containsKey("source")) {
            contact.setSource(trimToNull(stringValue(fields.get("source"))));
        }
        if (fields.containsKey("sourceUrl")) {
            contact.setSourceUrl(trimToNull(stringValue(fields.get("sourceUrl"))));
        }
        // 姓名统一口径：任一姓名段变化后重算 fullName，避免 fullName 与 first/last 长期不一致。
        if (fields.containsKey("firstName") || fields.containsKey("lastName")) {
            String first = trimToNull(contact.getFirstName());
            String last = trimToNull(contact.getLastName());
            if (first != null || last != null) {
                contact.setFullName(((first == null ? "" : first) + " " + (last == null ? "" : last)).trim());
            }
        }
        if (trimToNull(contact.getFullName()) == null) {
            throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                    .fieldError("fullName", "REQUIRED",
                            "fullName or firstName/lastName is required").build(),
                    "fullName or firstName/lastName is required");
        }
        if (contact.getSource() != null && !ContactEnums.ContactSource.names().contains(contact.getSource())) {
            throw ContactCreatePayload.invalidEnum("source", ContactEnums.ContactSource.names());
        }
    }

    /** 白名单列赋值（SQL 字面量转义），供条件 UPDATE 使用。 */
    private String buildUpdates(Contact contact) {
        StringBuilder sql = new StringBuilder();
        appendUpdate(sql, "full_name", sqlLiteral(contact.getFullName()));
        appendUpdate(sql, "first_name", sqlLiteral(contact.getFirstName()));
        appendUpdate(sql, "last_name", sqlLiteral(contact.getLastName()));
        appendUpdate(sql, "job_title", sqlLiteral(contact.getJobTitle()));
        appendUpdate(sql, "department", sqlLiteral(contact.getDepartment()));
        appendUpdate(sql, "email", sqlLiteral(contact.getEmail()));
        appendUpdate(sql, "email_status", sqlLiteral(contact.getEmailStatus()));
        appendUpdate(sql, "phone", sqlLiteral(contact.getPhone()));
        appendUpdate(sql, "linkedin_url", sqlLiteral(contact.getLinkedinUrl()));
        appendUpdate(sql, "country", sqlLiteral(contact.getCountry()));
        appendUpdate(sql, "source", sqlLiteral(contact.getSource()));
        appendUpdate(sql, "source_url", sqlLiteral(contact.getSourceUrl()));
        return sql.toString();
    }

    private void appendUpdate(StringBuilder sql, String column, String value) {
        if (value == null) {
            return;
        }
        if (!sql.isEmpty()) {
            sql.append(", ");
        }
        sql.append(column).append(" = ").append(value);
    }

    private String sqlLiteral(String value) {
        if (value == null) {
            return null;
        }
        return "'" + value.replace("'", "''") + "'";
    }

    private Map<String, Object> captureBefore(Contact contact) {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("fullName", contact.getFullName());
        before.put("firstName", contact.getFirstName());
        before.put("lastName", contact.getLastName());
        before.put("jobTitle", contact.getJobTitle());
        before.put("department", contact.getDepartment());
        before.put("email", contact.getEmail());
        before.put("emailStatus", contact.getEmailStatus());
        before.put("phone", contact.getPhone());
        before.put("linkedinUrl", contact.getLinkedinUrl());
        before.put("country", contact.getCountry());
        before.put("source", contact.getSource());
        before.put("sourceUrl", contact.getSourceUrl());
        return before;
    }

    private List<ContactFieldChangeDto> changesOf(Map<String, Object> before, Contact after) {
        List<ContactFieldChangeDto> changes = new ArrayList<>();
        addChange(changes, "fullName", before.get("fullName"), after.getFullName());
        addChange(changes, "firstName", before.get("firstName"), after.getFirstName());
        addChange(changes, "lastName", before.get("lastName"), after.getLastName());
        addChange(changes, "jobTitle", before.get("jobTitle"), after.getJobTitle());
        addChange(changes, "department", before.get("department"), after.getDepartment());
        addChange(changes, "email", before.get("email"), after.getEmail());
        addChange(changes, "emailStatus", before.get("emailStatus"), after.getEmailStatus());
        addChange(changes, "phone", before.get("phone"), after.getPhone());
        addChange(changes, "linkedinUrl", before.get("linkedinUrl"), after.getLinkedinUrl());
        addChange(changes, "country", before.get("country"), after.getCountry());
        addChange(changes, "source", before.get("source"), after.getSource());
        addChange(changes, "sourceUrl", before.get("sourceUrl"), after.getSourceUrl());
        return changes;
    }

    private void addChange(List<ContactFieldChangeDto> changes, String field, Object before, Object after) {
        if (!Objects.equals(before, after)) {
            changes.add(new ContactFieldChangeDto(field, before, after));
        }
    }

    // ------------------------------------------------------------------ 通用辅助

    private Contact requireContact(AuthenticatedOwner owner, String contactId) {
        Contact contact = contactMapper.findById(owner.requireOwnerId(), requireId(contactId, "contact"));
        if (contact == null) {
            throw BusinessException.notFound("contact");
        }
        return contact;
    }

    private Company requireCompany(AuthenticatedOwner owner, String companyId) {
        Company company = companyMapper.findById(owner.requireOwnerId(), requireId(companyId, "company"));
        if (company == null) {
            throw BusinessException.notFound("company");
        }
        return company;
    }

    /** 路径 id → Long；非数字按「不存在」处理（契约 PathIdParam 只约束字符集）。 */
    private Long requireId(String id, String entity) {
        if (id == null || id.isBlank()) {
            throw BusinessException.notFound(entity);
        }
        try {
            return Long.valueOf(id.trim());
        } catch (NumberFormatException ex) {
            throw BusinessException.notFound(entity);
        }
    }

    /** 白名单排序字段 → SQL 列；稳定排序兜底 ct.id。 */
    private String orderBy(SortWhitelist.Sort sort) {
        String column = switch (sort.field()) {
            case "companyName" -> "co.company_name";
            case "jobTitle" -> "ct.job_title";
            case "email" -> "ct.email";
            case "emailStatus" -> "ct.email_status";
            case "source" -> "ct.source";
            default -> "ct.full_name";
        };
        return "ORDER BY " + column + " " + sort.sqlKeyword().toUpperCase(Locale.ROOT) + ", ct.id ASC";
    }

    private ContactStatsDto toStatsDto(ContactMapper.ContactAggregate aggregate, long archived) {
        if (aggregate == null) {
            return new ContactStatsDto(0, 0, 0, 0, 0, archived);
        }
        return new ContactStatsDto(aggregate.getTotal(), aggregate.getContactable(),
                aggregate.getUnverified(), aggregate.getBlocked(), aggregate.getNoEmail(), archived);
    }

    /** archived 参数：{@code "1"}/{@code "true"} = 只看归档；其余 = 只看未归档。 */
    private Boolean archivedFilter(String archived) {
        String value = trimToNull(archived);
        if (value == null) {
            return Boolean.FALSE;
        }
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    private void audit(AuthenticatedOwner owner, Long entityId, String action, Object before, Object after) {
        auditEventMapper.insert(IdWorker.getId(), owner.requireOwnerId(), "contact", entityId, action,
                owner.requireUserId(), currentRequestId(), toJson(before), toJson(after), Instant.now());
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize audit payload", ex);
        }
    }

    private String currentRequestId() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            Object requestId = request.getAttribute("requestId");
            if (requestId != null) {
                return String.valueOf(requestId);
            }
        }
        return null;
    }

    /** 请求体规范化：字段顺序稳定，避免等价请求因键序不同被判成异体。 */
    private String canonicalBody(ContactImportPayload payload) {
        try {
            return objectMapper.writeValueAsString(payload.normalizedRows());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Unable to serialize import payload", ex);
        }
    }

    private static String firstNonBlank(String first, String second) {
        String trimmed = trimToNull(first);
        return trimmed != null ? trimmed : trimToNull(second);
    }

    private static String blankToNull(String value) {
        return trimToNull(value);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 邮箱归一：去空白 + 小写（大小写不敏感的唯一性与跨公司提示都依赖它）。 */
    private static String normalizeEmail(String email) {
        String trimmed = trimToNull(email);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    /**
     * 域名归一（与 Vue {@code rowDomain} 一致）：去空白、小写、去 {@code http(s)://}、去 {@code www.}、
     * 只保留第一个 {@code /} 之前的部分。CSV 只按归一后的域名精确匹配公司。
     */
    private static String normalizeDomain(String value) {
        String trimmed = trimToNull(value);
        if (trimmed == null) {
            return null;
        }
        String host = trimmed.toLowerCase(Locale.ROOT);
        if (host.startsWith("https://")) {
            host = host.substring("https://".length());
        } else if (host.startsWith("http://")) {
            host = host.substring("http://".length());
        }
        if (host.startsWith("www.")) {
            host = host.substring("www.".length());
        }
        int slash = host.indexOf('/');
        if (slash >= 0) {
            host = host.substring(0, slash);
        }
        return host.isEmpty() ? null : host;
    }

    private static String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 列表筛选条件（列表与统计共用，避免两处口径漂移）。 */
    private static final class Filter {
        private final Boolean archivedFilter;
        private final Long companyId;
        private final String keyword;
        private final String jobTitle;
        private final boolean jobTitleOther;
        private final String status;
        private final String source;
        private final String contactability;

        private Filter(Boolean archivedFilter, Long companyId, String keyword, String jobTitle,
                       boolean jobTitleOther, String status, String source, String contactability) {
            this.archivedFilter = archivedFilter;
            this.companyId = companyId;
            this.keyword = keyword;
            this.jobTitle = jobTitle;
            this.jobTitleOther = jobTitleOther;
            this.status = status;
            this.source = source;
            this.contactability = contactability;
        }

        static Filter of(ContactListQuery query) {
            String keyword = trimToNull(query.getKeyword());
            if (keyword != null && keyword.length() > 200) {
                throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                        .fieldError("keyword", "OUT_OF_RANGE", "keyword must not exceed 200 characters")
                        .build(), "keyword must not exceed 200 characters");
            }
            String jobTitle = trimToNull(query.getJobTitle());
            String status = trimToNull(query.getStatus());
            if (status != null && !ContactEnums.EMAIL_STATUS_FILTERS.contains(status)) {
                throw ContactCreatePayload.invalidEnum("status", ContactEnums.EMAIL_STATUS_FILTERS);
            }
            String source = trimToNull(query.getSource());
            if (source != null && !ContactEnums.ContactSource.names().contains(source)) {
                throw ContactCreatePayload.invalidEnum("source", ContactEnums.ContactSource.names());
            }
            String contactability = trimToNull(query.getContactability());
            if (contactability != null && !ContactEnums.CONTACTABILITY_FILTERS.contains(contactability)) {
                throw ContactCreatePayload.invalidEnum("contactability", ContactEnums.CONTACTABILITY_FILTERS);
            }
            String companyIdValue = trimToNull(query.getCompanyId());
            Long companyId = null;
            if (companyIdValue != null) {
                try {
                    companyId = Long.valueOf(companyIdValue);
                } catch (NumberFormatException ex) {
                    throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                            .fieldError("companyId", "INVALID_VALUE", "companyId must be numeric").build(),
                            "companyId must be numeric");
                }
            }
            Boolean archivedFilter = Boolean.FALSE;
            String archivedValue = trimToNull(query.getArchived());
            if (archivedValue != null) {
                if ("1".equals(archivedValue) || "true".equalsIgnoreCase(archivedValue)) {
                    archivedFilter = Boolean.TRUE;
                } else if ("0".equals(archivedValue) || "false".equalsIgnoreCase(archivedValue)) {
                    archivedFilter = Boolean.FALSE;
                } else {
                    throw BusinessException.validation(ErrorDetails.builder(ErrorKey.VALIDATION_FAILED.name())
                            .fieldError("archived", "INVALID_VALUE", "archived must be 0 or 1").build(),
                            "archived must be 0 or 1");
                }
            }
            return new Filter(ContactEnums.Contactability.ARCHIVED.name().equals(contactability) ? null : archivedFilter,
                    companyId, keyword,
                    ContactEnums.JOB_TITLE_OTHER.equals(jobTitle) ? null : jobTitle,
                    ContactEnums.JOB_TITLE_OTHER.equals(jobTitle), status, source, contactability);
        }
    }
}
