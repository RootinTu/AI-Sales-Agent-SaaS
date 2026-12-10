package com.yourcompany.salesagent.knowledge.application;

import java.util.concurrent.ThreadPoolExecutor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 知识库文档解析与向量化专用有界线程池，避免上传大 PDF 或调用 Embedding 接口阻塞 Web 请求线程。
 */
@Configuration
public class KnowledgeAsyncConfiguration {

	@Bean("knowledgeExecutor")
	public ThreadPoolTaskExecutor knowledgeExecutor() {
		var executor = new ThreadPoolTaskExecutor();
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(4);
		executor.setQueueCapacity(64);
		executor.setThreadNamePrefix("knowledge-ingest-");
		executor.setWaitForTasksToCompleteOnShutdown(true);
		executor.setAwaitTerminationSeconds(30);
		executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
		executor.initialize();
		return executor;
	}
}
