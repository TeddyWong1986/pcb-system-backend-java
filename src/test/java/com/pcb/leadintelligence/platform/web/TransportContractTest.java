package com.pcb.leadintelligence.platform.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 传输层契约证据：200/201/202 解包、400/422/409、错误键、请求 ID 回显、空集合。
 *
 * <p>为什么断言 JSON 的**形状**而不是只断言状态码：J02 的完成标准写的是「有合约或 MockMvc 证据」，
 * 状态码对了但 {@code details.errorKey} 拼错、{@code fieldErrors} 落成对象数组、201 的 {@code code}
 * 写成 201，都会让 Vue 侧静默走错分支而测试全绿。所以这里逐键读取。
 *
 * <p>为什么探针控制器放在测试源码里：J06/J07 之前没有业务接口，若把探针放主源码，它会进入生产 jar
 * 并污染 {@code /v3/api-docs} 的机器比对。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"local", "http-probe"})
@org.springframework.context.annotation.Import(HttpProbeSecurityConfiguration.class)
class TransportContractTest {

    private static final String PROBE = "/api/v1/probe";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("200：成功封套 code=200/message=success/data 平铺/timestamp")
    void successEnvelopeShape() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/ok").param("echo", "hello"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(200);
        assertThat(body.get("message").asText()).isEqualTo("success");
        assertThat(body.get("data").get("echo").asText()).isEqualTo("hello");
        assertThat(body.get("timestamp").asText()).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z");
        assertThat(body.has("details")).isFalse();
    }

    @Test
    @DisplayName("201：HTTP 201，但封套 code 仍为 200（Vue 拦截器只解 code=200）")
    void createdKeepsEnvelopeCode() throws Exception {
        MvcResult result = mvc.perform(post(PROBE + "/created")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyName\":\"Alpha GmbH\",\"website\":\"alpha.de\",\"countryCode\":\"DE\"}"))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(200);
        assertThat(body.get("message").asText()).isEqualTo("success");
        assertThat(body.get("data").get("id").asText()).isEqualTo("PRB-0001");
    }

    @Test
    @DisplayName("202：HTTP 202 表示已受理，封套 code 仍为 200")
    void acceptedIsAsync() throws Exception {
        MvcResult result = mvc.perform(post(PROBE + "/accepted"))
                .andExpect(status().isAccepted())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(200);
        assertThat(body.get("data").get("state").asText()).isEqualTo("QUEUED");
    }

    @Test
    @DisplayName("422：校验失败 → details.errorKey=VALIDATION_FAILED + fieldErrors[{field,errorKey,message}]")
    void validationFailureShape() throws Exception {
        MvcResult result = mvc.perform(post(PROBE + "/created")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyName\":\"\",\"website\":\"\",\"countryCode\":\"DEU\",\"employeeSize\":-1}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(422);
        assertThat(body.get("data").isNull()).isTrue();
        assertThat(body.get("details").get("errorKey").asText()).isEqualTo("VALIDATION_FAILED");

        JsonNode fieldErrors = body.get("details").get("fieldErrors");
        assertThat(fieldErrors.isArray()).isTrue();
        List<String> fields = new ArrayList<>();
        fieldErrors.forEach(item -> {
            fields.add(item.get("field").asText());
            assertThat(item.get("errorKey").asText()).isNotBlank();
            assertThat(item.get("message").asText()).isNotBlank();
        });
        assertThat(fields).contains("companyName", "website", "countryCode", "employeeSize");
    }

    @Test
    @DisplayName("400：请求体不是合法 JSON → MALFORMED_REQUEST")
    void malformedBodyIs400() throws Exception {
        MvcResult result = mvc.perform(post(PROBE + "/created")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not-json"))
                .andExpect(status().isBadRequest())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(400);
        assertThat(body.get("details").get("errorKey").asText()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    @DisplayName("404：不存在 → NOT_FOUND，消息不回显内部异常类名")
    void notFoundShape() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/missing/abc"))
                .andExpect(status().isNotFound())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(404);
        assertThat(body.get("details").get("errorKey").asText()).isEqualTo("NOT_FOUND");
    }

    @Test
    @DisplayName("409：冲突 → STALE_VERSION，且 details.currentVersion 平铺在 details 顶层")
    void conflictCarriesCurrentVersion() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/conflict"))
                .andExpect(status().isConflict())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(409);
        JsonNode details = body.get("details");
        assertThat(details.get("errorKey").asText()).isEqualTo("STALE_VERSION");
        assertThat(details.get("currentVersion").asInt()).isEqualTo(3);
        assertThat(details.has("extras")).isFalse();
    }

    @Test
    @DisplayName("500：兜底不外泄异常消息")
    void internalErrorHidesCause() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/boom"))
                .andExpect(status().isInternalServerError())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(500);
        assertThat(body.get("details").get("errorKey").asText()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.get("message").asText()).doesNotContain("内部细节");
    }

    @Test
    @DisplayName("空集合：records=[] 且 total=0，不是 null")
    void emptyCollectionIsArray() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/empty"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode data = read(result).get("data");
        assertThat(data.get("records").isArray()).isTrue();
        assertThat(data.get("records")).isEmpty();
        assertThat(data.get("total").asLong()).isZero();
        assertThat(data.get("page").asInt()).isEqualTo(1);
        assertThat(data.get("size").asInt()).isEqualTo(20);
    }

    @Test
    @DisplayName("分页默认值：不传 page/size → 1 与 20")
    void pageDefaults() throws Exception {
        JsonNode data = read(mvc.perform(get(PROBE + "/page")).andExpect(status().isOk()).andReturn()).get("data");
        assertThat(data.get("page").asInt()).isEqualTo(1);
        assertThat(data.get("size").asInt()).isEqualTo(20);
        assertThat(data.get("records")).hasSize(2);
    }

    @Test
    @DisplayName("422：size 超过 100 → PAGE_SIZE_EXCEEDED，details 带 maxSize 与 size 字段错误")
    void pageSizeExceeded() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/page").param("size", "100000"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();

        JsonNode details = read(result).get("details");
        assertThat(details.get("errorKey").asText()).isEqualTo("PAGE_SIZE_EXCEEDED");
        assertThat(details.get("maxSize").asInt()).isEqualTo(100);
        JsonNode fieldErrors = details.get("fieldErrors");
        assertThat(fieldErrors).hasSize(1);
        assertThat(fieldErrors.get(0).get("field").asText()).isEqualTo("size");
    }

    @Test
    @DisplayName("422：未知排序字段 → UNSUPPORTED_SORT，形状同契约 unsupportedSort 示例")
    void unsupportedSort() throws Exception {
        MvcResult result = mvc.perform(get(PROBE + "/page").param("sort", "secretColumn,asc"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();

        JsonNode body = read(result);
        JsonNode details = body.get("details");
        assertThat(details.get("errorKey").asText()).isEqualTo("UNSUPPORTED_SORT");
        assertThat(details.has("sort")).as("details 顶层不再挂 sort/allowed，避免同一语义两种形状").isFalse();
        assertThat(details.has("allowed")).isFalse();

        JsonNode entry = details.get("fieldErrors").get(0);
        assertThat(entry.get("field").asText()).isEqualTo("sort");
        assertThat(entry.get("errorKey").asText()).isEqualTo("UNSUPPORTED_SORT");
        assertThat(entry.get("message").asText()).startsWith("allowed fields are ")
                .contains("companyName", "countryCode");
    }

    @Test
    @DisplayName("错误 message 一律英文单句（契约 §5），中文只出现在日志与文案层")
    void errorMessagesAreEnglish() throws Exception {
        List<JsonNode> bodies = List.of(
                read(mvc.perform(post(PROBE + "/created").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"companyName\":\"\"}")).andReturn()),
                read(mvc.perform(get(PROBE + "/missing/abc")).andReturn()),
                read(mvc.perform(get(PROBE + "/conflict")).andReturn()),
                read(mvc.perform(get(PROBE + "/boom")).andReturn()),
                read(mvc.perform(get(PROBE + "/page").param("size", "100000")).andReturn()),
                read(mvc.perform(get(PROBE + "/page").param("sort", "secretColumn")).andReturn()),
                read(mvc.perform(get("/api/v1/companies")).andReturn()));

        bodies.forEach(body -> {
            String message = body.get("message").asText();
            assertThat(message).as("message 不得含中文：%s", message).doesNotContainPattern("[\\u4e00-\\u9fff]");
            assertThat(message).isNotBlank();
            body.get("details").path("fieldErrors").forEach(item ->
                    assertThat(item.get("message").asText()).doesNotContainPattern("[\\u4e00-\\u9fff]"));
        });
    }

    @Test
    @DisplayName("请求 ID：合法值原样回显，且 4xx 与 2xx 一致")
    void requestIdEchoedOnSuccessAndFailure() throws Exception {
        String id = "req-7f3a.2026_11";
        MvcResult ok = mvc.perform(get(PROBE + "/ok").header("X-Request-Id", id))
                .andExpect(status().isOk()).andReturn();
        assertThat(ok.getResponse().getHeader("X-Request-Id")).isEqualTo(id);

        MvcResult bad = mvc.perform(get(PROBE + "/conflict").header("X-Request-Id", id))
                .andExpect(status().isConflict()).andReturn();
        assertThat(bad.getResponse().getHeader("X-Request-Id")).isEqualTo(id);
    }

    @Test
    @DisplayName("请求 ID：缺少或非法时生成新值，长度不超过 64")
    void requestIdGeneratedWhenMissingOrIllegal() throws Exception {
        MvcResult generated = mvc.perform(get(PROBE + "/ok")).andExpect(status().isOk()).andReturn();
        String generatedId = generated.getResponse().getHeader("X-Request-Id");
        assertThat(generatedId).isNotBlank().hasSizeLessThanOrEqualTo(64);

        MvcResult replaced = mvc.perform(get(PROBE + "/ok").header("X-Request-Id", "<script>"))
                .andExpect(status().isOk()).andReturn();
        String replacedId = replaced.getResponse().getHeader("X-Request-Id");
        assertThat(replacedId).doesNotContain("<").isNotEqualTo("<script>");
    }

    @Test
    @DisplayName("未认证访问业务路径 → 401 UNAUTHENTICATED，形态与 ErrorResponse 一致")
    void unauthenticatedUsesSameEnvelope() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/companies"))
                .andExpect(status().isUnauthorized())
                .andReturn();

        JsonNode body = read(result);
        assertThat(body.get("code").asInt()).isEqualTo(401);
        assertThat(body.get("data").isNull()).isTrue();
        assertThat(body.get("details").get("errorKey").asText()).isEqualTo("UNAUTHENTICATED");
        assertThat(body.get("timestamp").asText()).isNotBlank();
        assertThat(result.getResponse().getHeader("X-Request-Id")).isNotBlank();
    }

    private JsonNode read(MvcResult result) throws Exception {
        String json = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(json).as("响应体应该是 JSON 而不是空或 HTML").isNotBlank();
        return objectMapper.readTree(json);
    }
}
