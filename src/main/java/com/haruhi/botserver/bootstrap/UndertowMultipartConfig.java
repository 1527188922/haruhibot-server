package com.haruhi.botserver.bootstrap;

import com.haruhi.botserver.infrastructure.web.MultipartLimits;
import jakarta.servlet.MultipartConfigElement;
import org.springframework.boot.web.embedded.undertow.UndertowServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * multipart 上传限制（本项目用 undertow，不是 tomcat）
 * <p>
 * 为什么不写在 application.yml：这些阈值是容器解析行为，只对启动阶段生效，
 * 放在配置文件里除了多一处声明没有别的好处，而且 {@code server.tomcat.*} 在 undertow 下完全无效。
 * 数值统一由 {@link MultipartLimits} 声明，这里只负责接线。
 * <p>
 * 为什么设置 {@code DeploymentInfo#setDefaultMultipartConfig} 而不是定义
 * {@code MultipartConfigElement} bean：undertow 解析 multipart 时先看 servlet 自身注册的配置，
 * 没有才回退到 deployment 的默认值（{@code ManagedServlet} 的逻辑）。给 deployment 设默认值，
 * 项目里所有 servlet（包括 Boot 注册的 DispatcherServlet）都生效，不依赖 Boot 内部的注册顺序。
 * <p>
 * 注意：限制的粒度是「每个 servlet」，无法按接口单独设置——{@code /add} 想要 50MB
 * 而 {@code /search} 想要 1MB 是做不到的，只能在接口内部再按业务校验。
 */
@Configuration
public class UndertowMultipartConfig {

    @Bean
    public WebServerFactoryCustomizer<UndertowServletWebServerFactory> multipartCustomizer() {
        MultipartConfigElement config = new MultipartConfigElement(
                MultipartLimits.location(),
                MultipartLimits.MAX_FILE_BYTES,
                MultipartLimits.MAX_REQUEST_BYTES,
                MultipartLimits.FILE_SIZE_THRESHOLD);
        return factory -> factory.addDeploymentInfoCustomizers(
                deploymentInfo -> deploymentInfo.setDefaultMultipartConfig(config));
    }
}
