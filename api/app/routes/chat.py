from __future__ import annotations

import json
import time
from collections.abc import AsyncIterator
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Response, status
from fastapi.responses import StreamingResponse

from app.audit import AuditEvent
from app.auth import CurrentPrincipal
from app.deps import Container, get_container
from app.observability import request_id_var
from app.schemas import ChatRequest, ConversationOut, ConversationSummary, MeOut, ModelOut, TurnOut
from app.store import Conversation

router = APIRouter(prefix="/v1", tags=["chat"])
ContainerDep = Annotated[Container, Depends(get_container)]


def _sse(event: str, data: dict[str, object]) -> bytes:
    return f"event: {event}\ndata: {json.dumps(data, default=str)}\n\n".encode()


@router.get("/me", response_model=MeOut)
async def me(principal: CurrentPrincipal) -> MeOut:
    p = principal.policy
    return MeOut(
        subject=principal.subject,
        email=principal.email,
        role=principal.role,
        tables={t: sorted(cols) for t, cols in sorted(p.columns.items())},
        can_view_admin=p.can_view_audit,
    )


@router.get("/models", response_model=list[ModelOut])
async def models(_: CurrentPrincipal, c: ContainerDep) -> list[ModelOut]:
    return [
        ModelOut(
            id=m.id, label=m.label, description=m.description, effort=m.sql_effort, default=m.id == c.models.default
        )
        for m in c.models.list()
    ]


@router.post("/chat")
async def chat(body: ChatRequest, principal: CurrentPrincipal, c: ContainerDep) -> StreamingResponse:
    model_id = body.model or c.models.default
    if not c.models.has(model_id):
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, detail=f"unknown model {model_id}")

    allowed, retry_after = c.limiter.check(principal.subject)
    if not allowed:
        await c.audit.record(
            AuditEvent(
                request_id=request_id_var.get(),
                user_sub=principal.subject,
                user_email=principal.email,
                role=principal.role,
                model=model_id,
                question=body.question,
                outcome="rate_limited",
            )
        )
        raise HTTPException(
            status.HTTP_429_TOO_MANY_REQUESTS,
            detail="rate limit exceeded",
            headers={"Retry-After": str(int(retry_after) + 1)},
        )

    conversation: Conversation | None = None
    if body.conversation_id is not None:
        conversation = c.conversations.get(str(body.conversation_id), principal.subject)
        if conversation is None:
            raise HTTPException(status.HTTP_404_NOT_FOUND, detail="conversation not found or expired")
        conversation.model = model_id  # model choice is per conversation; switching is allowed
    else:
        conversation = c.conversations.create(principal.subject, model_id, body.question)

    async def stream() -> AsyncIterator[bytes]:
        async for ev in c.chat.ask(
            principal=principal, question=body.question, model_id=model_id, conversation=conversation
        ):
            yield _sse(ev.event, ev.data)

    return StreamingResponse(
        stream(), media_type="text/event-stream", headers={"X-Accel-Buffering": "no", "Cache-Control": "no-store"}
    )


def _summary(conv: Conversation, ttl: int) -> ConversationSummary:
    return ConversationSummary(
        id=conv.id,
        title=conv.title,
        model=conv.model,
        updated_at=conv.updated_at,
        expires_at=conv.updated_at + ttl,
        turns=len(conv.turns),
    )


@router.get("/conversations", response_model=list[ConversationSummary])
async def list_conversations(principal: CurrentPrincipal, c: ContainerDep) -> list[ConversationSummary]:
    return [_summary(conv, c.conversations.ttl) for conv in c.conversations.list_for(principal.subject)]


@router.get("/conversations/{conversation_id}", response_model=ConversationOut)
async def get_conversation(conversation_id: str, principal: CurrentPrincipal, c: ContainerDep) -> ConversationOut:
    conv = c.conversations.get(conversation_id, principal.subject)
    if conv is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, detail="conversation not found or expired")
    s = _summary(conv, c.conversations.ttl)
    return ConversationOut(
        **s.model_dump(),
        history=[
            TurnOut(
                question=t.question,
                sql=t.sql,
                answer=t.answer,
                columns=t.columns,
                rows=t.rows,
                truncated=t.truncated,
                error=t.error,
                created_at=t.created_at,
            )
            for t in conv.turns
        ],
    )


@router.delete("/conversations/{conversation_id}", status_code=204)
async def delete_conversation(conversation_id: str, principal: CurrentPrincipal, c: ContainerDep) -> Response:
    if not c.conversations.delete(conversation_id, principal.subject):
        raise HTTPException(status.HTTP_404_NOT_FOUND, detail="conversation not found or expired")
    return Response(status_code=204)


@router.get("/time")
async def server_time() -> dict[str, float]:
    return {"now": time.time()}
