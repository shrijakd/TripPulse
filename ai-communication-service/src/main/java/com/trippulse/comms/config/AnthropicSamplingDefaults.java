package com.trippulse.comms.config;

import org.springframework.ai.model.anthropic.autoconfigure.AnthropicChatProperties;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Removes Spring AI's default sampling parameters from the Anthropic chat options.
 *
 * <p>Spring AI 1.1 defaults {@code temperature} to 0.8 and puts it in every request. Claude Opus
 * 5.5 (and every Claude model from Opus 4.7 on) rejects sampling parameters with HTTP 400, so with
 * the default every call would fail and every message would be a template. A blank value in YAML
 * does not reliably reset a bound Double, so the options are cleared here, after binding and
 * before the chat model is built from them. Set
 * {@code trippulse.comms.llm.sampling-parameters=true} to keep them for an older model.
 */
class AnthropicSamplingDefaults implements BeanPostProcessor {

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof AnthropicChatProperties properties && properties.getOptions() != null) {
            properties.getOptions().setTemperature(null);
            properties.getOptions().setTopP(null);
            properties.getOptions().setTopK(null);
        }
        return bean;
    }
}
