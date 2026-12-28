package com.hookrelay.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    OpenAPI hookRelayOpenApi() {
        return new OpenAPI().info(new Info()
                .title("HookRelay API")
                .version("1.0.0")
                .description("Reliable webhook delivery and distributed job queue engine"));
    }
}
