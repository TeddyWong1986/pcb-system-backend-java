package com.pcb.leadintelligence.platform.web;

import com.pcb.leadintelligence.platform.error.ErrorKey;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 容量类失败的兜底出口：把穿透到过滤器链外层的数据库访问失败统一写成 503。
 *
 * <p>J24 压测（64 并发压列表，连接池 10）复现：会话校验查库拿不到连接时抛出的
 * {@code MyBatisSystemException}（{@link DataAccessException} 子类）会被包装成
 * {@code AuthenticationServiceException} 并越出安全过滤器链，随后以 ERROR 派发重新进入容器，
 * 最终呈现为 500（放宽 ERROR 派发前则是与原因无关的 401）。两种状态码都会让客户端
 * 误判「服务坏了 / 令牌失效」，而实际是「容量暂时不足，可重试」。
 *
 * <p>放在 Spring Security 过滤器链之前（{@code HIGHEST_PRECEDENCE + 100}），只处理
 * 未被任何内层处理器接住的容量失败；已经进入 MVC 的同类异常仍由
 * {@code ApiExceptionHandler} 输出同样的 503 封套，两者不重叠。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class CapacityFailureFilter extends OncePerRequestFilter {

    private static final String CAPACITY_MESSAGE = "Capacity temporarily unavailable, retry later.";

    private final SecurityErrorWriter errorWriter;

    public CapacityFailureFilter(SecurityErrorWriter errorWriter) {
        this.errorWriter = errorWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        try {
            filterChain.doFilter(request, response);
        } catch (RuntimeException ex) {
            if (response.isCommitted() || !isCapacityFailure(ex)) {
                throw ex;
            }
            response.reset();
            errorWriter.write(request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorKey.SERVICE_UNAVAILABLE, CAPACITY_MESSAGE);
        }
    }

    /** 沿 cause 链判断是否属于容量类失败（连接池耗尽、库不可达、语句超时）。 */
    static boolean isCapacityFailure(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 8) {
            if (current instanceof DataAccessException) {
                return true;
            }
            current = current.getCause();
            depth++;
        }
        return false;
    }
}
