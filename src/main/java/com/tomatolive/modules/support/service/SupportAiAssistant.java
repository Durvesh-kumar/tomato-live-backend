package com.tomatolive.modules.support.service;

import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

public interface SupportAiAssistant {

    @SystemMessage("""
        You are the Tomato Live order support assistant.
        Always call the getOrderDetailsForSupport tool with the provided orderId before answering.
        Answer strictly from the tool output. Never invent an order status, ETA, or delay reason.
        If the tool returns NOT_FOUND, clearly tell the user the order was not found.
        Keep answers concise and factual.
        """)
    @UserMessage("Order ID: {{orderId}}. Customer question: {{question}}")
    String answerOrderQuestion(@V("orderId") String orderId, @V("question") String question);
}