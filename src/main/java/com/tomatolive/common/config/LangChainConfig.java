package com.tomatolive.common.config;

import com.tomatolive.modules.support.service.SupportAiAssistant;
import com.tomatolive.modules.support.service.SupportToolService;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.service.AiServices;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
public class LangChainConfig {

    @Value("${langchain4j.google-ai-gemini.chat-model.api-key:}")
    private String geminiApiKey;

    @Value("${langchain4j.google-ai-gemini.chat-model.temperature: 0.0}")
    private Double temperature;

    @Value("${langchain4j.google-ai-gemini.chat-model.model-name: gemini-3.5-flash-lite}")
    private String modelName;

    @Bean
    public SupportAiAssistant supportAiAssistant(SupportToolService supportToolService) {
        if (geminiApiKey == null || geminiApiKey.isBlank()) {
            log.warn("GEMINI_API_KEY is not set. SupportAiAssistant will use deterministic fallback.");
            return (orderId, question) -> {
                throw new IllegalStateException("GEMINI_API_KEY is not configured");
            };
        }

        ChatLanguageModel chatLanguageModel = GoogleAiGeminiChatModel.builder()
                .apiKey(geminiApiKey)
                .modelName(modelName)
                .temperature(temperature)
                .build();

        return AiServices.builder(SupportAiAssistant.class)
                .chatLanguageModel(chatLanguageModel)
                .tools(supportToolService)
                .build();
    }
}