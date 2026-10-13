"""Explicit, fail-closed registry for approved LOLA tools."""
from __future__ import annotations
from dataclasses import dataclass
from typing import Any, Callable, Mapping


class ToolRegistryError(Exception):
    """Base error for governed tool dispatch."""


class ToolNotFound(ToolRegistryError):
    pass


class ToolPermissionDenied(ToolRegistryError):
    pass


@dataclass(frozen=True)
class ToolSpec:
    name: str
    handler: Callable[[Mapping[str, Any]], Any]
    required_permissions: frozenset[str] = frozenset()

    def __post_init__(self) -> None:
        if not self.name or not self.name.isidentifier():
            raise ValueError("Tool name must be a nonempty identifier")
        if not callable(self.handler):
            raise TypeError("Tool handler must be callable")
        if not isinstance(self.required_permissions, frozenset) or not all(
            isinstance(permission, str) and bool(permission)
            for permission in self.required_permissions
        ):
            raise ValueError("Permissions must be a frozenset of nonempty strings")


class ToolRegistry:
    def __init__(self) -> None:
        self._tools: dict[str, ToolSpec] = {}

    def register(self, spec: ToolSpec) -> None:
        if spec.name in self._tools:
            raise ValueError(f"Duplicate tool: {spec.name}")
        self._tools[spec.name] = spec

    def names(self) -> tuple[str, ...]:
        return tuple(sorted(self._tools))

    def execute(self, name: str, arguments: Mapping[str, Any], *, permissions: frozenset[str] = frozenset()) -> Any:
        spec = self._tools.get(name)
        if spec is None:
            raise ToolNotFound(name)
        if not isinstance(arguments, Mapping):
            raise TypeError("Tool arguments must be a mapping")
        if not isinstance(permissions, frozenset):
            raise TypeError("Permissions must be a frozenset")
        if not spec.required_permissions.issubset(permissions):
            raise ToolPermissionDenied(name)
        return spec.handler(dict(arguments))
