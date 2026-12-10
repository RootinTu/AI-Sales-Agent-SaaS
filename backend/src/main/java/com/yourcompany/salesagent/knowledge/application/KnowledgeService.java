package com.yourcompany.salesagent.knowledge.application;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.multipart.MultipartFile;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.yourcompany.salesagent.ai.application.*;
import com.yourcompany.salesagent.ai.infrastructure.PythonAiClient;
import com.yourcompany.salesagent.auth.security.AuthPrincipal;
import com.yourcompany.salesagent.file.application.FileStorageService;
import com.yourcompany.salesagent.file.domain.UploadedFile;
import com.yourcompany.salesagent.knowledge.api.*;
import com.yourcompany.salesagent.knowledge.infrastructure.*;

@Service
public class KnowledgeService {
	private static final Logger LOGGER = LoggerFactory.getLogger(KnowledgeService.class);
	private final KnowledgeMapper mapper;
	private final FileStorageService files;
	private final PythonAiClient python;
	private final AiModelService models;
	private final ModelCallRecorder recorder;
	private final Clock clock;
	private final TransactionTemplate transactions;
	private final Executor knowledgeExecutor;

	public KnowledgeService(KnowledgeMapper mapper, FileStorageService files, PythonAiClient python,
			AiModelService models, ModelCallRecorder recorder, Clock clock, PlatformTransactionManager tx) {
		this(mapper, files, python, models, recorder, clock, tx, Runnable::run);
	}

	@Autowired
	public KnowledgeService(KnowledgeMapper mapper, FileStorageService files, PythonAiClient python,
			AiModelService models, ModelCallRecorder recorder, Clock clock, PlatformTransactionManager tx,
			@Qualifier("knowledgeExecutor") Executor knowledgeExecutor) {
		this.mapper = mapper; this.files = files; this.python = python; this.models = models;
		this.recorder = recorder; this.clock = clock; this.transactions = new TransactionTemplate(tx);
		this.knowledgeExecutor = knowledgeExecutor == null ? Runnable::run : knowledgeExecutor;
	}
	public IPage<KnowledgeDocumentResponse> find(AuthPrincipal actor, String query, String category, int page, int size) {
		return mapper.selectDocuments(new Page<>(page + 1L, size), actor.organizationId(), actor.memberId(), query.strip(), category)
				.convert(row -> response(actor, row));
	}
	public KnowledgeDocumentResponse get(AuthPrincipal actor, UUID id) { return response(actor, require(actor, id, false)); }
	public IPage<KnowledgeChunkResponse> chunks(AuthPrincipal actor, UUID id, int page, int size) {
		require(actor, id, false);
		return mapper.selectChunks(new Page<>(page + 1L, size), actor.organizationId(), actor.memberId(), id);
	}
	public UploadedFile download(AuthPrincipal actor, UUID id) {
		var row = require(actor, id, false);
		return files.requireActive(actor.organizationId(), row.getFileId());
	}
	public KnowledgeDocumentResponse upload(AuthPrincipal actor, KnowledgeDocumentRequest input, MultipartFile file) {
		requireWriter(actor);
		requireEmbeddingQuotaIfNeeded(actor);
		validateFilename(file.getOriginalFilename());
		var row = transactions.execute(tx -> {
			var uploaded = files.upload(actor, null, file);
			var id = UUID.randomUUID();
			mapper.insertDocument(actor.organizationId(), actor.memberId(), id, uploaded.id(), input, clock.instant());
			return require(actor, id, false);
		});
		return enqueueProcessing(actor, Objects.requireNonNull(row));
	}

	public KnowledgeDocumentResponse uploadBytes(
			AuthPrincipal actor,
			KnowledgeDocumentRequest input,
			String filename,
			String contentType,
			byte[] content) {
		requireWriter(actor);
		requireEmbeddingQuotaIfNeeded(actor);
		validateFilename(filename);
		var row = transactions.execute(tx -> {
			var uploaded = files.uploadContent(actor, null, filename, contentType, content);
			var id = UUID.randomUUID();
			mapper.insertDocument(actor.organizationId(), actor.memberId(), id, uploaded.id(), input, clock.instant());
			return require(actor, id, false);
		});
		return enqueueProcessing(actor, Objects.requireNonNull(row));
	}
	public KnowledgeDocumentResponse createText(AuthPrincipal actor, KnowledgeTextRequest request) {
		requireWriter(actor);
		requireEmbeddingQuotaIfNeeded(actor);
		var row = transactions.execute(tx -> {
			var filename = request.metadata().title().substring(0, Math.min(request.metadata().title().length(), 240)) + ".txt";
			var file = files.uploadContent(actor, null, filename, "text/plain", request.content().getBytes(StandardCharsets.UTF_8));
			var id = UUID.randomUUID();
			mapper.insertDocument(actor.organizationId(), actor.memberId(), id, file.id(), request.metadata(), clock.instant());
			return require(actor, id, false);
		});
		return enqueueProcessing(actor, Objects.requireNonNull(row));
	}
	public KnowledgeDocumentResponse edit(AuthPrincipal actor, UUID id, KnowledgeDocumentRequest input) {
		var row = transactions.execute(tx -> {
			var current = requireManage(actor, id);
			requireIdle(current);
			if (input.version() == null) throw new KnowledgeException("请携带资料版本后重试");
			if ("PRIVATE".equals(input.visibility()) && !actor.memberId().equals(current.getUploadedByMemberId()))
				throw new KnowledgeException("只有资料上传者可以将资料设为个人私有");
			if (mapper.updateMetadata(actor.organizationId(), id, input, clock.instant()) != 1) throw conflict();
			var updated = require(actor, id, false);
			if (!current.getTitle().equals(input.title()) || !current.getCategory().equals(input.category())) {
				start(actor, updated, updated.getFileId(), updated.getVersion());
				return require(actor, id, false);
			}
			return updated;
		});
		return "PROCESSING".equals(Objects.requireNonNull(row).getStatus()) ? enqueueProcessing(actor, row) : response(actor, row);
	}
	public KnowledgeDocumentResponse reprocess(AuthPrincipal actor, UUID id, long version, MultipartFile replacement) {
		var row = startReprocess(actor, id, version, replacement);
		return enqueueProcessing(actor, row);
	}

	private KnowledgeDocumentResponse reprocessSync(AuthPrincipal actor, UUID id, long version, MultipartFile replacement) {
		var row = startReprocess(actor, id, version, replacement);
		return process(actor, row);
	}

	private KnowledgeDocumentRow startReprocess(AuthPrincipal actor, UUID id, long version, MultipartFile replacement) {
		requireEmbeddingQuotaIfNeeded(actor);
		if (replacement != null) validateFilename(replacement.getOriginalFilename());
		return Objects.requireNonNull(transactions.execute(tx -> {
			var current = requireManage(actor, id);
			requireIdle(current);
			UUID fileId = replacement == null ? current.getFileId() : files.upload(actor, null, replacement).id();
			start(actor, current, fileId, version);
			return require(actor, id, false);
		}));
	}
	public KnowledgeDocumentResponse state(AuthPrincipal actor, UUID id, KnowledgeStateRequest input) {
		return transactions.execute(tx -> {
			requireManage(actor, id);
			if (mapper.updateState(actor.organizationId(), id, input.enabled(), input.version(), clock.instant()) != 1) throw conflict();
			return get(actor, id);
		});
	}
	public void delete(AuthPrincipal actor, UUID id, long version) {
		transactions.executeWithoutResult(tx -> {
			requireManage(actor, id);
			if (mapper.deleteDocument(actor.organizationId(), id, version, clock.instant()) != 1) throw conflict();
			mapper.deleteChunks(actor.organizationId(), id);
		});
	}
	public KnowledgeBackfillResponse backfillEmbeddings(AuthPrincipal actor) {
		if (!"OWNER".equals(actor.role()) && !"ADMIN".equals(actor.role())) {
			throw new AccessDeniedException("只有管理员可以批量补齐知识库向量索引");
		}
		var configuration = models.findEmbeddingRuntimeConfiguration(actor.organizationId(), actor.memberId())
				.orElseGet(() -> models.requireRuntimeConfiguration(actor.organizationId(), actor.memberId()));
		var pending = mapper.selectDocumentsNeedingEmbedding(
				actor.organizationId(), actor.memberId(), configuration.embeddingModel(), 20);
		int processed = 0, succeeded = 0, failed = 0;
		for (var doc : pending) {
			if (!canManage(actor, doc)) continue;
			processed++;
			try {
				var updated = reprocessSync(actor, doc.getId(), doc.getVersion(), null);
				if ("READY".equals(updated.status()) && updated.embeddedChunkCount() > 0) {
					succeeded++;
				}
				else {
					failed++;
				}
			}
			catch (RuntimeException ignored) {
				failed++;
			}
		}
		int remaining = mapper.selectDocumentsNeedingEmbedding(
				actor.organizationId(), actor.memberId(), configuration.embeddingModel(), 100).size();
		return new KnowledgeBackfillResponse(processed, succeeded, failed, remaining, configuration.embeddingModel());
	}

	public KnowledgeAnswerResponse ask(AuthPrincipal actor, KnowledgeQueryRequest request) {
		models.requireAvailableTokenQuota(actor.organizationId(), actor.memberId());
		requireEmbeddingQuotaIfNeeded(actor);
		if (request.documentId() != null) require(actor, request.documentId(), false);
		var configuration = models.requireRuntimeConfiguration(actor.organizationId(), actor.memberId());
		var embeddingConfig = models.findEmbeddingRuntimeConfiguration(actor.organizationId(), actor.memberId()).orElse(configuration);
		var merged = new LinkedHashMap<UUID, MergedCandidate>();
		var searchStarted = clock.instant();
		long embedMs = 0L, vectorDbMs = 0L, lexicalDbMs = 0L, adjacentDbMs = 0L;
		try {
			var prepared = python.prepareKnowledgeSearch(request.question(), embeddingConfig, models.defaultEmbeddingDimensions());
			embedMs = Math.max(0L, clock.millis() - searchStarted.toEpochMilli());
			if (prepared.embeddingUsage() != null) {
				recordEmbedding(actor, embeddingConfig,
						prepared.embeddingModel() != null ? prepared.embeddingModel() : embeddingConfig.embeddingModel(),
						prepared.embeddingUsage(), searchStarted, "KNOWLEDGE_QUERY_EMBED");
			}
			var queryVector = formatVectorLiteral(prepared.queryEmbedding());
			if (queryVector != null) {
				var embeddingModel = prepared.embeddingModel() != null ? prepared.embeddingModel() : embeddingConfig.embeddingModel();
				var vecStart = clock.millis();
				var vectorHits = mapper.selectVectorCandidates(
						actor.organizationId(), actor.memberId(), queryVector, embeddingModel, request.documentId());
				vectorDbMs = Math.max(0L, clock.millis() - vecStart);
				for (int i = 0; i < vectorHits.size(); i++) {
					var hit = vectorHits.get(i);
					merged.put(hit.id(), new MergedCandidate(hit.toChunk(), hit.vectorScore(), i + 1, null, false));
				}
			}
			var searchQuery = prepared.searchQuery();
			if (searchQuery != null && !searchQuery.isBlank()) {
				var lexStart = clock.millis();
				var lexicalHits = mapper.selectCandidates(actor.organizationId(), actor.memberId(), searchQuery, request.documentId());
				lexicalDbMs = Math.max(0L, clock.millis() - lexStart);
				for (int i = 0; i < lexicalHits.size(); i++) {
					var hit = lexicalHits.get(i);
					int rank = i + 1;
					merged.compute(hit.id(), (key, existing) -> existing == null
							? new MergedCandidate(hit, null, null, rank, false)
							: new MergedCandidate(existing.chunk(), existing.vectorScore(), existing.vectorRank(), rank, existing.adjacent()));
				}
			}
		}
		catch (PythonAiClient.PythonAiException e) { throw new AiModelConnectionException("知识检索服务暂不可用，请稍后重试", e); }
		if (merged.isEmpty()) return noSources();
		var adjStart = clock.millis();
		expandAdjacentChunks(actor, merged);
		adjacentDbMs = Math.max(0L, clock.millis() - adjStart);
		var candidates = merged.values().stream().limit(66).toList();
		var payload = candidates.stream().map(candidate -> {
			var item = new LinkedHashMap<String, Object>();
			var metadata = new LinkedHashMap<String, Object>();
			metadata.put("document_id", candidate.chunk().documentId().toString());
			metadata.put("chunk_index", candidate.chunk().chunkIndex());
			if (candidate.chunk().pageNumber() != null) metadata.put("page_number", candidate.chunk().pageNumber());
			if (candidate.adjacent()) metadata.put("adjacent", true);
			item.put("id", candidate.chunk().id().toString());
			item.put("title", candidate.chunk().title());
			item.put("content", candidate.chunk().content());
			item.put("metadata", metadata);
			if (candidate.vectorScore() != null) item.put("vector_score", candidate.vectorScore());
			if (candidate.vectorRank() != null) item.put("vector_rank", candidate.vectorRank());
			if (candidate.lexicalRank() != null) item.put("lexical_rank", candidate.lexicalRank());
			return (Map<String, Object>) item;
		}).toList();
		var retrievalTelemetry = new LinkedHashMap<String, Object>();
		retrievalTelemetry.put("questionCharacters", request.question().length());
		retrievalTelemetry.put("embedMs", embedMs);
		retrievalTelemetry.put("vectorDbMs", vectorDbMs);
		retrievalTelemetry.put("lexicalDbMs", lexicalDbMs);
		retrievalTelemetry.put("adjacentDbMs", adjacentDbMs);
		retrievalTelemetry.put("retrievalTotalMs", embedMs + vectorDbMs + lexicalDbMs + adjacentDbMs);
		retrievalTelemetry.put("candidateCount", candidates.size());
		var started = clock.instant();
		PythonAiClient.PythonKnowledgeAnswer answer;
		try {
			answer = python.answerKnowledge(configuration, request.question(), payload);
		}
		catch (RuntimeException e) {
			record(actor, configuration, retrievalTelemetry, null, started, "FAILED");
			throw new AiModelConnectionException("知识库问答失败，请检查模型配置和 AI 服务状态", e);
		}
		record(actor, configuration, retrievalTelemetry, answer, started, "SUCCEEDED");
		var byId = candidates.stream().collect(Collectors.toMap(c -> c.chunk().id().toString(), MergedCandidate::chunk));
		var sources = new ArrayList<KnowledgeAnswerResponse.Source>();
		if (answer.sources() != null) for (var source : answer.sources()) {
			var chunk = byId.get(source.id());
			if (chunk == null || mapper.sourceAvailable(actor.organizationId(), actor.memberId(), chunk.id(), chunk.revision()) != 1)
				return new KnowledgeAnswerResponse("相关资料已更新或不可访问，请重新提问。", List.of(), usage(answer));
			sources.add(new KnowledgeAnswerResponse.Source(chunk.id(), chunk.documentId(), chunk.title(), chunk.chunkIndex(),
					chunk.pageNumber(), chunk.content(), source.score(), chunk.revision()));
		}
		if (answer.content() == null || answer.content().isBlank()) {
			if (sources.isEmpty()) return noSources();
			throw new KnowledgeException("模型未返回回答，请重新提问");
		}
		if (sources.isEmpty()) {
			return new KnowledgeAnswerResponse(answer.content(), List.of(), usage(answer));
		}
		return new KnowledgeAnswerResponse(answer.content(), sources, usage(answer));
	}

	/**
	 * 为高分命中的前 3 份文档补齐紧邻后置切片（如第 1 页概述命中后自动补第 2 页参数/限额条款），
	 * 避免规程类长文档因首页标题相似度更高而漏掉关键数值页。
	 */
	private void expandAdjacentChunks(AuthPrincipal actor, LinkedHashMap<UUID, MergedCandidate> merged) {
		var topDocAnchors = new LinkedHashMap<UUID, MergedCandidate>();
		for (var candidate : merged.values()) {
			topDocAnchors.putIfAbsent(candidate.chunk().documentId(), candidate);
			if (topDocAnchors.size() >= 3) break;
		}
		for (var entry : topDocAnchors.entrySet()) {
			var anchor = entry.getValue();
			int nextIdx = anchor.chunk().chunkIndex() + 1;
			var adjacentList = mapper.selectAdjacentChunks(actor.organizationId(), actor.memberId(), entry.getKey(), List.of(nextIdx));
			if (adjacentList == null || adjacentList.isEmpty()) continue;
			for (var neighbor : adjacentList) {
				if (merged.containsKey(neighbor.id())) continue;
				Double inheritedScore = anchor.vectorScore() != null
						? Math.max(0.44, anchor.vectorScore() - 0.04)
						: null;
				merged.put(neighbor.id(), new MergedCandidate(neighbor, inheritedScore, null, null, true));
			}
		}
	}
	private void start(AuthPrincipal actor, KnowledgeDocumentRow row, UUID fileId, long version) {
		if (mapper.beginProcessing(actor.organizationId(), row.getId(), fileId, version, clock.instant()) != 1) throw conflict();
		mapper.deleteChunks(actor.organizationId(), row.getId());
	}
	private void requireEmbeddingQuotaIfNeeded(AuthPrincipal actor) {
		if (!models.usesIndependentAgentEmbedding(actor.organizationId(), actor.memberId())) {
			models.requireAvailableEmbeddingQuota(actor.organizationId(), actor.memberId());
		}
	}
	private KnowledgeDocumentResponse enqueueProcessing(AuthPrincipal actor, KnowledgeDocumentRow snapshot) {
		try {
			knowledgeExecutor.execute(() -> {
				try {
					process(actor, snapshot);
				}
				catch (RuntimeException exception) {
					LOGGER.warn("Background knowledge ingestion failed for document {}", snapshot.getId(), exception);
				}
			});
		}
		catch (RejectedExecutionException exception) {
			LOGGER.warn("Knowledge ingest queue is full, marking document {} failed", snapshot.getId());
			transactions.executeWithoutResult(tx -> mapper.completeProcessing(
					actor.organizationId(),
					snapshot.getId(),
					snapshot.getRevision(),
					0,
					0,
					"当前知识库解析任务较多，请稍后点击重新解析",
					clock.instant()));
			return get(actor, snapshot.getId());
		}
		return get(actor, snapshot.getId());
	}

	private KnowledgeDocumentResponse process(AuthPrincipal actor, KnowledgeDocumentRow snapshot) {
		PythonAiClient.PythonDocument parsed;
		var optionalConfig = models.findEmbeddingRuntimeConfiguration(actor.organizationId(), actor.memberId())
				.orElseGet(() -> models.findRuntimeConfiguration(actor.organizationId(), actor.memberId()).orElse(null));
		var started = clock.instant();
		try {
			var file = files.requireActive(actor.organizationId(), snapshot.getFileId());
			parsed = python.ingestDocument(
					file.getOriginalFilename(),
					snapshot.getTitle(),
					snapshot.getCategory(),
					file.getContent(),
					optionalConfig,
					models.defaultEmbeddingDimensions());
			if (parsed.chunks() == null || parsed.chunks().isEmpty() || parsed.chunks().size() > 1000)
				throw new KnowledgeException("文档解析未返回有效片段");
		}
		catch (RuntimeException e) {
			var error = e.getMessage() != null && e.getMessage().startsWith("Document: ")
					? e.getMessage().substring(10) : "文档解析服务暂不可用或文件无法解析，请重新解析";
			transactions.executeWithoutResult(tx -> mapper.completeProcessing(actor.organizationId(), snapshot.getId(), snapshot.getRevision(), 0, 0, error, clock.instant()));
			return get(actor, snapshot.getId());
		}
		if (optionalConfig != null && parsed.embeddingUsage() != null) {
			recordEmbedding(actor, optionalConfig,
					parsed.embeddingModel() != null ? parsed.embeddingModel() : optionalConfig.embeddingModel(),
					parsed.embeddingUsage(), started, "KNOWLEDGE_INGEST_EMBED");
		}
		transactions.executeWithoutResult(tx -> {
			var current = mapper.lockDocument(actor.organizationId(), actor.memberId(), snapshot.getId());
			if (current == null || current.getRevision() != snapshot.getRevision() || !"PROCESSING".equals(current.getStatus())) return;
			for (var chunk : parsed.chunks()) {
				var vectorLiteral = formatVectorLiteral(chunk.embedding());
				var chunkEmbeddingModel = vectorLiteral != null ? parsed.embeddingModel() : null;
				mapper.insertChunk(actor.organizationId(), UUID.randomUUID(), snapshot.getId(),
						snapshot.getRevision(), chunk.chunkIndex(), chunk.pageNumber(), chunk.content(), chunk.searchTerms(),
						vectorLiteral, chunkEmbeddingModel);
			}
			mapper.completeProcessing(actor.organizationId(), snapshot.getId(), snapshot.getRevision(), parsed.chunks().size(), parsed.characterCount(), null, clock.instant());
		});
		return get(actor, snapshot.getId());
	}
	private void recordEmbedding(AuthPrincipal actor, AiModelRuntimeConfiguration configuration, String modelName,
			PythonAiClient.PythonUsage usage, Instant started, String promptName) {
		recorder.record(new ModelCallRecordRequest(actor.organizationId(), actor.memberId(), null, null, null,
				"KNOWLEDGE_EMBEDDING", configuration.provider(), modelName != null ? modelName : configuration.embeddingModel(),
				null, "knowledge-embed-v1", promptName, "SUCCEEDED", 1,
				usage.toModelUsage(), Math.max(0, clock.millis() - started.toEpochMilli()), null, null,
				Map.of(), Map.of(), null, null, started, clock.instant()));
	}
	static String formatVectorLiteral(List<Double> values) {
		if (values == null || values.isEmpty()) return null;
		var sb = new StringBuilder(values.size() * 10 + 2);
		sb.append('[');
		for (int i = 0; i < values.size(); i++) {
			var value = values.get(i);
			if (value == null || !Double.isFinite(value)) return null;
			if (i > 0) sb.append(',');
			sb.append(value);
		}
		sb.append(']');
		return sb.toString();
	}
	private record MergedCandidate(KnowledgeChunkResponse chunk, Double vectorScore, Integer vectorRank, Integer lexicalRank, boolean adjacent) {}
	private void record(AuthPrincipal actor, AiModelRuntimeConfiguration configuration, Map<String, Object> inputSnapshot,
			PythonAiClient.PythonKnowledgeAnswer answer, Instant started, String status) {
		recorder.record(new ModelCallRecordRequest(actor.organizationId(), actor.memberId(), null, null, null,
				"KNOWLEDGE_QA", configuration.provider(), answer == null || answer.model() == null ? configuration.model() : answer.model(),
				answer == null ? null : answer.providerRequestId(), "knowledge-v1", "knowledge-answer-v1", status, 1,
				usage(answer), Math.max(0, clock.millis() - started.toEpochMilli()), null, null,
				inputSnapshot, Map.of("sourceCount", answer == null || answer.sources() == null ? 0 : answer.sources().size()),
				"FAILED".equals(status) ? "KNOWLEDGE_MODEL_FAILED" : null, null, started, clock.instant()));
	}
	private static ModelUsage usage(PythonAiClient.PythonKnowledgeAnswer answer) { return answer == null || answer.usage() == null ? null : answer.usage().toModelUsage(); }
	private static KnowledgeAnswerResponse noSources() { return new KnowledgeAnswerResponse("当前可访问的知识库中没有找到足够相关的资料，请补充资料或换一种问法。", List.of(), null); }
	private KnowledgeDocumentRow require(AuthPrincipal actor, UUID id, boolean lock) {
		var row = lock ? mapper.lockDocument(actor.organizationId(), actor.memberId(), id) : mapper.selectDocument(actor.organizationId(), actor.memberId(), id);
		if (row == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资料不存在或无权访问");
		return row;
	}
	private KnowledgeDocumentRow requireManage(AuthPrincipal actor, UUID id) {
		requireWriter(actor);
		var row = require(actor, id, true);
		if (!canManage(actor, row)) throw new AccessDeniedException("只有上传者或管理员可以管理该资料");
		return row;
	}
	private static void requireWriter(AuthPrincipal actor) { if ("VIEWER".equals(actor.role())) throw new AccessDeniedException("只读成员不能修改知识库"); }
	private static boolean canManage(AuthPrincipal actor, KnowledgeDocumentRow row) {
		return !"VIEWER".equals(actor.role()) && (actor.memberId().equals(row.getUploadedByMemberId()) || "OWNER".equals(actor.role()) || "ADMIN".equals(actor.role()));
	}
	private static KnowledgeDocumentResponse response(AuthPrincipal actor, KnowledgeDocumentRow row) { return KnowledgeDocumentResponse.from(row, canManage(actor, row)); }
	private void requireIdle(KnowledgeDocumentRow row) {
		if ("PROCESSING".equals(row.getStatus()) && row.getUpdatedAt().isAfter(clock.instant().minus(Duration.ofMinutes(10))))
			throw new KnowledgeException("资料正在解析，请稍后重试");
	}
	private static void validateFilename(String filename) {
		if (filename == null || !filename.toLowerCase(Locale.ROOT).matches(".*\\.(pdf|docx|txt|md|markdown)$"))
			throw new KnowledgeException("支持 PDF、DOCX、TXT 和 Markdown 文件");
	}
	private static OptimisticLockingFailureException conflict() { return new OptimisticLockingFailureException("资料已更新，请刷新后重试"); }
}
