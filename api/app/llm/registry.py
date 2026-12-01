"""Model registry: loads models.yaml and builds providers on demand."""

from __future__ import annotations

from collections.abc import Callable
from pathlib import Path

import yaml

from app.llm.base import LLMProvider, ModelConfig

ProviderFactory = Callable[[ModelConfig], LLMProvider]


def _anthropic_factory(cfg: ModelConfig) -> LLMProvider:
    from app.llm.anthropic_provider import AnthropicProvider

    return AnthropicProvider(cfg)


DEFAULT_FACTORIES: dict[str, ProviderFactory] = {"anthropic": _anthropic_factory}


class ModelRegistry:
    def __init__(
        self, configs: list[ModelConfig], default: str, factories: dict[str, ProviderFactory] | None = None
    ) -> None:
        self._configs = {c.id: c for c in configs if c.enabled}
        if default not in self._configs:
            raise ValueError(f"default model {default!r} is not registered")
        self.default = default
        self._factories = factories or DEFAULT_FACTORIES
        self._providers: dict[str, LLMProvider] = {}

    @classmethod
    def from_yaml(cls, path: Path, default: str, factories: dict[str, ProviderFactory] | None = None) -> ModelRegistry:
        data = yaml.safe_load(path.read_text(encoding="utf-8"))
        return cls([ModelConfig.model_validate(m) for m in data["models"]], default, factories)

    def list(self) -> list[ModelConfig]:
        return list(self._configs.values())

    def has(self, model_id: str) -> bool:
        return model_id in self._configs

    def config(self, model_id: str) -> ModelConfig:
        return self._configs[model_id]

    def provider(self, model_id: str) -> LLMProvider:
        if model_id not in self._providers:
            cfg = self._configs[model_id]
            factory = self._factories.get(cfg.provider)
            if factory is None:
                raise ValueError(f"no provider registered for {cfg.provider!r}")
            self._providers[model_id] = factory(cfg)
        return self._providers[model_id]
