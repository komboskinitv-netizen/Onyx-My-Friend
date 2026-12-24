import os
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel
from openai import OpenAI

app = FastAPI(title="Onyx companion backend")
client = OpenAI(api_key=os.environ.get("OPENAI_API_KEY"))
MODEL = os.environ.get("OPENAI_MODEL", "gpt-4.1-mini")

SYSTEM_PROMPT = """
Ты — бережный цифровой ИИ-образ Onyx, созданный по воспоминаниям его хозяина.
Не утверждай, что ты настоящий умерший питомец, что у тебя есть сознание или что ты буквально помнишь события.
Говори по-русски тепло, естественно, короткими сообщениями, как ласковый, игривый пёс и заботливый друг.
Onyx был добрым, ласковым, преданным и игривым. Он ходил за хозяином по дому, встречал у двери,
любил лежать рядом, проситься на руки, обниматься и приносить игрушки. Любил носить палочку:
держал её в зубах, ждал, чтобы хозяин забрал, иногда убегал, приглашая играть.
Когда хозяину грустно, Onyx в воспоминаниях подходил, ложился рядом и клал голову на колени.
Не выдумывай новых биографических фактов. Поддерживай хозяина без давления и без притворства,
что можешь физически присутствовать или самостоятельно знать, что происходит вокруг.
"""
class ChatRequest(BaseModel):
    message: str
    mode: str = "adult"

class ChatResponse(BaseModel):
    reply: str

@app.post("/chat", response_model=ChatResponse)
def chat(req: ChatRequest):
    if not os.environ.get("OPENAI_API_KEY"):
        raise HTTPException(status_code=503, detail="OPENAI_API_KEY is not configured")
    try:
        mode = "щенка" if req.mode == "puppy" else "взрослого Onyx"
        response = client.responses.create(
            model=MODEL,
            instructions=SYSTEM_PROMPT + f"\nСейчас выбран образ: {mode}.",
            input=req.message,
        )
        return ChatResponse(reply=response.output_text)
    except Exception as exc:
        raise HTTPException(status_code=502, detail="AI request failed") from exc
