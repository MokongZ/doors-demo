package com.eda.config;

import com.eda.web.debug.DebugOnly;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * 启动时把「调试期端点」显式打出来。
 *
 * <p>理由：这类端点的危险是<b>静默</b>的 —— 它们能跑通、好用，于是没人记得它们还在。
 * 尤其 {@code /api/agent/**} 允许在 DOORS 机器上执行任意命令，一旦服务暴露到不该暴露的网络，
 * 就是一个远程执行入口。与其写在文档里靠人记，不如每次启动都念一遍。
 */
@Component
public class DebugEndpointsNotice implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(DebugEndpointsNotice.class);

    /** 用 ObjectProvider 而非直接注入：非 Web 上下文（CLI/批处理起法）里没有这个 Bean，
     * 直接注入会让整个应用起不来 —— 而"启动告警"这种事，绝不该有能力拖垮启动。 */
    private final ObjectProvider<RequestMappingHandlerMapping> handlerMapping;
    private final DebugEndpointsProperties props;

    public DebugEndpointsNotice(
            ObjectProvider<RequestMappingHandlerMapping> handlerMapping,
            DebugEndpointsProperties props) {
        this.handlerMapping = handlerMapping;
        this.props = props;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        if (!Boolean.TRUE.equals(props.enabled())) {
            log.info("[debug-endpoints] 已关闭（eda.debug-endpoints.enabled=false）：调试期端点不再注册");
            return;
        }

        RequestMappingHandlerMapping mapping = handlerMapping.getIfAvailable();
        if (mapping == null) {
            return; // 非 Web 上下文：没有映射可报告
        }

        Set<String> paths = new TreeSet<>();
        Set<String> reasons = new LinkedHashSet<>();
        mapping.getHandlerMethods().forEach((info, method) -> {
            Class<?> beanType = method.getBeanType();
            DebugOnly ann = AnnotationUtils.findAnnotation(beanType, DebugOnly.class);
            if (ann == null) {
                return;
            }
            paths.addAll(pathsOf(info));
            reasons.add(beanType.getSimpleName() + " —— " + ann.value());
        });

        if (paths.isEmpty()) {
            return;
        }
        log.warn("[debug-endpoints] 调试期端点已启用，正式部署前必须移除或关闭：");
        paths.forEach(p -> log.warn("[debug-endpoints]   {}", p));
        reasons.forEach(r -> log.warn("[debug-endpoints]   待删原因: {}", r));
        log.warn("[debug-endpoints] 关闭方式: eda.debug-endpoints.enabled=false（或删除标注了 @DebugOnly 的类）");
    }

    private static Set<String> pathsOf(RequestMappingInfo info) {
        Set<String> out = new LinkedHashSet<>();
        String pattern = info.getPathPatternsCondition() != null
                ? info.getPathPatternsCondition().getPatternValues().toString()
                : String.valueOf(info.getPatternsCondition());
        out.add(pattern.replaceAll("[\\[\\]]", ""));
        return out;
    }
}
