package com.haruhi.botserver.bootstrap;

import com.haruhi.botserver.infrastructure.web.MultipartLimits;
import io.undertow.servlet.Servlets;
import io.undertow.servlet.api.DeploymentInfo;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.embedded.undertow.UndertowDeploymentInfoCustomizer;
import org.springframework.boot.web.embedded.undertow.UndertowServletWebServerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * multipart 限制确实落到了 undertow 的 DeploymentInfo 上（不启动容器也能验证接线）
 */
class UndertowMultipartConfigTest {

    @Test
    void appliesLimitsToDeploymentInfo() {
        UndertowServletWebServerFactory factory = new UndertowServletWebServerFactory();
        new UndertowMultipartConfig().multipartCustomizer().customize(factory);

        assertEquals(1, factory.getDeploymentInfoCustomizers().size());
        UndertowDeploymentInfoCustomizer customizer = factory.getDeploymentInfoCustomizers().iterator().next();

        // 每个 servlet 没单独配 multipart 时，undertow 会回退到 deployment 的默认值
        DeploymentInfo deploymentInfo = Servlets.deployment();
        customizer.customize(deploymentInfo);
        assertNotNull(deploymentInfo.getDefaultMultipartConfig());
        assertEquals(MultipartLimits.MAX_FILE_BYTES,
                deploymentInfo.getDefaultMultipartConfig().getMaxFileSize());
        assertEquals(MultipartLimits.MAX_REQUEST_BYTES,
                deploymentInfo.getDefaultMultipartConfig().getMaxRequestSize());
        assertEquals(MultipartLimits.FILE_SIZE_THRESHOLD,
                deploymentInfo.getDefaultMultipartConfig().getFileSizeThreshold());
    }
}
