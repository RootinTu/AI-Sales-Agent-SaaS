import asyncio
import math
from dataclasses import dataclass
from typing import Any

import httpx
from openai import AsyncOpenAI

from app.core.config import settings
from app.features.knowledge.schemas import EmbeddingConfiguration
from app.llm.schemas import ModelUsage

DEFAULT_EMBEDDING_DIMENSIONS = 1024
DEFAULT_EMBEDDING_CONCURRENCY = 4


@dataclass(frozen=True)
class EmbeddingBatchResult:
    vectors: list[list[float]]
    usage: ModelUsage | None
    model: str


def is_ark_multimodal_embedding(configuration: EmbeddingConfiguration) -> bool:
    """判断是否为火山方舟多模态向量模型（走 /embeddings/multimodal 端点）。"""
    model_lower = configuration.model.strip().lower()
    return "embedding-vision" in model_lower


def resolve_batch_size(configuration: EmbeddingConfiguration) -> int:
    """根据模型规格选择安全的单批文本条数。

    qwen3.7-text-embedding-flash 单批上限 20 条；text-embedding-v3/v4 单批上限 10 条；
    doubao-embedding-vision 多模态接口单次请求生成 1 条融合向量，固定为 1。
    """
    if is_ark_multimodal_embedding(configuration):
        return 1
    if configuration.batch_size is not None:
        return configuration.batch_size
    model_lower = configuration.model.strip().lower()
    if "text-embedding-v3" in model_lower or "text-embedding-v4" in model_lower:
        return 10
    if "qwen" in model_lower or "dashscope" in configuration.base_url.lower() or "maas.aliyuncs.com" in configuration.base_url.lower():
        return 20
    return 32


def _create_openai_client(configuration: EmbeddingConfiguration) -> AsyncOpenAI:
    return AsyncOpenAI(
        api_key=configuration.api_key,
        base_url=configuration.base_url,
        timeout=settings.request_timeout_seconds,
        max_retries=1,
    )


def _create_http_client() -> httpx.AsyncClient:
    return httpx.AsyncClient(timeout=settings.request_timeout_seconds)


def _normalize_vector_dimensions(raw_vector: list[float], target_dimensions: int) -> list[float]:
    if len(raw_vector) == target_dimensions:
        return raw_vector
    if len(raw_vector) > target_dimensions:
        # 兼容部分默认返回 2048 维的多模态模型：按 MRL 截断并做 L2 归一化
        sliced = raw_vector[:target_dimensions]
        norm = math.sqrt(sum(v * v for v in sliced))
        if norm > 0:
            return [v / norm for v in sliced]
        return sliced
    raise ValueError(f"向量维度不匹配：期望 {target_dimensions}，实际 {len(raw_vector)}")


def _extract_multimodal_vector(payload: dict[str, Any]) -> list[float]:
    data = payload.get("data")
    if isinstance(data, dict) and isinstance(data.get("embedding"), list):
        return [float(value) for value in data["embedding"]]
    if isinstance(data, list) and data:
        first = data[0]
        if isinstance(first, dict) and isinstance(first.get("embedding"), list):
            return [float(value) for value in first["embedding"]]
    raise ValueError("火山方舟多模态向量接口未返回有效的 embedding 数据")


async def _embed_ark_multimodal(texts: list[str], configuration: EmbeddingConfiguration) -> EmbeddingBatchResult:
    endpoint = f"{configuration.base_url.rstrip('/')}/embeddings/multimodal"
    headers = {
        "Authorization": f"Bearer {configuration.api_key}",
        "Content-Type": "application/json",
    }
    semaphore = asyncio.Semaphore(DEFAULT_EMBEDDING_CONCURRENCY)

    async with _create_http_client() as client:
        async def run_single(text: str) -> tuple[list[float], int, int]:
            async with semaphore:
                body: dict[str, Any] = {
                    "model": configuration.model,
                    "encoding_format": "float",
                    "dimensions": configuration.dimensions,
                    "input": [{"type": "text", "text": text}],
                }
                response = await client.post(endpoint, headers=headers, json=body)
                if response.status_code == 400 and "dimension" in response.text.lower():
                    fallback_body = {
                        "model": configuration.model,
                        "encoding_format": "float",
                        "input": [{"type": "text", "text": text}],
                    }
                    response = await client.post(endpoint, headers=headers, json=fallback_body)
                response.raise_for_status()
                payload = response.json()
                raw_vector = _extract_multimodal_vector(payload)
                vector = _normalize_vector_dimensions(raw_vector, configuration.dimensions)
                usage_obj = payload.get("usage") if isinstance(payload, dict) else None
                prompt_tokens = int((usage_obj or {}).get("prompt_tokens") or 0)
                total_tokens = int((usage_obj or {}).get("total_tokens") or prompt_tokens)
                return vector, prompt_tokens, total_tokens

        results = await asyncio.gather(*(run_single(text) for text in texts))

    all_vectors: list[list[float]] = []
    input_tokens = 0
    total_tokens = 0
    for vector, prompt_tokens, item_total_tokens in results:
        all_vectors.append(vector)
        input_tokens += prompt_tokens
        total_tokens += item_total_tokens

    usage = (
        ModelUsage(input_tokens=input_tokens, output_tokens=0, total_tokens=total_tokens)
        if total_tokens > 0 or input_tokens > 0
        else None
    )
    return EmbeddingBatchResult(vectors=all_vectors, usage=usage, model=configuration.model)


async def embed_texts(texts: list[str], configuration: EmbeddingConfiguration) -> EmbeddingBatchResult:
    """异步分批生成文本向量，并汇总精确 Token 消耗。"""
    if not texts:
        return EmbeddingBatchResult(vectors=[], usage=None, model=configuration.model)

    if is_ark_multimodal_embedding(configuration):
        return await _embed_ark_multimodal(texts, configuration)

    batch_size = max(1, resolve_batch_size(configuration))
    batches = [texts[index:index + batch_size] for index in range(0, len(texts), batch_size)]
    semaphore = asyncio.Semaphore(DEFAULT_EMBEDDING_CONCURRENCY)
    client = _create_openai_client(configuration)

    async def run_batch(batch: list[str]) -> tuple[list[list[float]], int, int]:
        async with semaphore:
            response = await client.embeddings.create(
                model=configuration.model,
                input=batch,
                dimensions=configuration.dimensions,
                encoding_format="float",
            )
            ordered = sorted(response.data, key=lambda item: item.index)
            vectors = [_normalize_vector_dimensions([float(value) for value in item.embedding], configuration.dimensions) for item in ordered]
            if len(vectors) != len(batch):
                raise ValueError(f"向量接口返回数量异常：期望 {len(batch)}，实际 {len(vectors)}")
            prompt_tokens = int(getattr(response.usage, "prompt_tokens", 0) or 0) if response.usage else 0
            total_tokens = int(getattr(response.usage, "total_tokens", prompt_tokens) or prompt_tokens) if response.usage else 0
            return vectors, prompt_tokens, total_tokens

    try:
        batch_results = await asyncio.gather(*(run_batch(batch) for batch in batches))
    finally:
        await client.close()

    all_vectors: list[list[float]] = []
    input_tokens = 0
    total_tokens = 0
    for vectors, batch_prompt_tokens, batch_total_tokens in batch_results:
        all_vectors.extend(vectors)
        input_tokens += batch_prompt_tokens
        total_tokens += batch_total_tokens

    usage = (
        ModelUsage(input_tokens=input_tokens, output_tokens=0, total_tokens=total_tokens)
        if total_tokens > 0 or input_tokens > 0
        else None
    )
    return EmbeddingBatchResult(vectors=all_vectors, usage=usage, model=configuration.model)
