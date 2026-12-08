package com.pcb.leadintelligence.platform.web;

import com.pcb.leadintelligence.platform.error.BusinessException;
import com.pcb.leadintelligence.platform.error.ErrorKey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 传输层探针控制器——**只存在于测试类路径**（{@code src/test/java}），且只在 {@code http-probe}
 * profile 下装配，因此不会打进生产 jar，也不会污染运行时 OpenAPI 文档。
 *
 * <p>存在的理由：M1 的传输层规则（201/202 解包、400/422/409 形状、请求 ID 回显、空集合）必须在
 * J06/J07 才有真实业务接口之前就能验证。若等业务接口出现再验证，一个「封套写错但业务正确」的缺陷
 * 会同时污染后面所有任务的自检结论。本控制器不接触数据库，也不暴露业务数据。
 */
@RestController
@RequestMapping("/api/v1/probe")
@Profile("http-probe")
public class HttpProbeController {

    /** 200 + 封套解包 + 回显请求 ID。 */
    @GetMapping("/ok")
    public ResponseEntity<ApiResponse<Map<String, Object>>> ok(@RequestParam(required = false) String echo) {
        return ResponseEntity.ok(ApiResponse.success(Map.of("echo", echo == null ? "" : echo, "kind", "ok")));
    }

    /** 201：创建成功。封套 code 仍为 200（见 {@link ApiResponse} 类注释）。 */
    @PostMapping("/created")
    public ResponseEntity<ApiResponse<Map<String, Object>>> created(@RequestBody @Valid CreatePayload payload) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.created(Map.of("id", "PRB-0001", "companyName", payload.companyName())));
    }

    /** 202：异步受理。 */
    @PostMapping("/accepted")
    public ResponseEntity<ApiResponse<Map<String, Object>>> accepted() {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.accepted(Map.of("taskId", "TASK-0001", "state", "QUEUED")));
    }

    /** 空集合：{@code records: []} + total 0，而不是 null。 */
    @GetMapping("/empty")
    public ResponseEntity<ApiResponse<PageResult<Map<String, Object>>>> empty(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        PageRequest request = PageRequest.of(page, size, SortWhitelist.of("companyName", "companyName").parse(null));
        return ResponseEntity.ok(ApiResponse.success(PageResult.of(List.of(), 0L, request)));
    }

    /** 分页 + 排序解析：非法 size / 非法 sort 由解析器转成 422。 */
    @GetMapping("/page")
    public ResponseEntity<ApiResponse<PageResult<Map<String, Object>>>> page(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) String sort) {
        SortWhitelist whitelist = SortWhitelist.of("companyName", "companyName", "countryCode", "contacts");
        PageRequest request = PageRequest.of(page, size, whitelist.parse(sort));
        List<Map<String, Object>> rows = List.of(
                Map.of("companyName", "Alpha GmbH", "countryCode", "DE"),
                Map.of("companyName", "Beta Ltd", "countryCode", "GB"));
        return ResponseEntity.ok(ApiResponse.success(PageResult.slice(rows, request)));
    }

    /** 不存在语义 → {@code 404 / NOT_FOUND}。 */
    @GetMapping("/missing/{id}")
    public ResponseEntity<ApiResponse<Map<String, Object>>> missing(@PathVariable String id) {
        throw BusinessException.notFound("Probe resource not found: " + id);
    }

    /** 冲突语义 → {@code 409 / STALE_VERSION}，验证 {@code details.currentVersion} 的透出。 */
    @GetMapping("/conflict")
    public ResponseEntity<ApiResponse<Map<String, Object>>> conflict() {
        throw new BusinessException(ErrorKey.STALE_VERSION,
                "The record was modified by someone else.",
                ErrorDetails.Builder.key(ErrorKey.STALE_VERSION.name())
                        .put("currentVersion", 3)
                        .build());
    }

    /** 刻意制造 500：验证兜底分支不泄露异常消息。 */
    @GetMapping("/boom")
    public ResponseEntity<ApiResponse<Map<String, Object>>> boom() {
        throw new IllegalStateException("内部细节不应出现在响应体里");
    }

    /** 校验样例请求体，用于证明 422 的 fieldErrors 结构与字段级 errorKey。 */
    public record CreatePayload(
            @NotBlank(message = "must not be blank") String companyName,
            @NotBlank(message = "must not be blank") String website,
            @NotNull(message = "must not be null") @Size(min = 2, max = 2, message = "size must be between 2 and 2")
            String countryCode,
            @Min(value = 0, message = "must be greater than or equal to 0") Integer employeeSize) {
    }
}
