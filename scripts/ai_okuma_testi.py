#!/usr/bin/env python3
"""Ekstre metnini ya da ekran görüntüsü OCR dökümünü maskeleyip OpenRouter üzerinden bir modele okutur.

Kullanım:
  python3 -I llm_test.py --model M dosya.txt ...            # PDF metni
  python3 -I llm_test.py --model M --ocr a.ocr.txt ...       # Vision OCR dökümü (x y w h metin), her dosya ayrı istek
  python3 -I llm_test.py --model M --ocr --combine a b c     # aynı ekranın kaydırılmış görüntüleri: tek istek
  python3 -I llm_test.py --mask-only ...                     # yalnızca gönderilecek metni gösterir, hiçbir şey göndermez

Gizlilik: istekte data_collection=deny ve zdr=true istenir (yalnızca veri saklamayan sağlayıcılar).
"""
import argparse, json, os, re, sys, time, urllib.request, urllib.error
from decimal import Decimal, InvalidOperation

MASKS = [
    (re.compile(r"(?im)^.*(kimlik|kimiük|adres|daire|cadde|mahalle|sokak|blok\b|apt\b|çankaya|ankara\s*/).*$"), "[KİŞİSEL BİLGİ SATIRI]"),
    (re.compile(r"TR\d{2}(?:\s?\d{4}){5}\s?\d{2}", re.I), "[IBAN]"),
    (re.compile(r"\b\d{4}[ \-]?(?:\d{2}[\*xX]{2}|[\*xX]{4})[ \-]?[\*xX]{4}[ \-]?(\d{4})\b"), r"**** \1"),
    (re.compile(r"\b\d{12}(\d{4})\b"), r"**** \1"),
    (re.compile(r"\b\d{7}\*{4}"), "[NO]"),
    (re.compile(r"\b[1-9]\d{10}\b"), "[NO]"),
    (re.compile(r"(?i)(m[üu]şteri\s*(no|numaras[ıi])\s*:?\s*)\d+"), r"\1[NO]"),
    (re.compile(r"(?im)^(\s*(sn\.?|say[ıi]n|ad\s*soyad|ad[ıi]\s*soyad[ıi]|isim)\b[:\s]*).*$"), r"\1[AD]"),
    (re.compile(r"(?<!\d)0?5\d{2}\s?\d{3}\s?\d{2}\s?\d{2}\b"), "[TEL]"),
    (re.compile(r"[\w.+-]+@[\w-]+\.[\w.]+"), "[EPOSTA]"),
]
LOOKALIKE = str.maketrans("АВЕКМНОРСТХаеорсх", "ABEKMHOPCTXaeopcx")  # OCR'ın Kiril harfleri

def mask(text, names):
    text = text.translate(LOOKALIKE)
    for rx, rep in MASKS:
        text = rx.sub(rep, text)
    for n in names:
        if n.strip():
            text = re.sub(re.escape(n), "[AD]", text, flags=re.I)
    return text

def ocr_rows(dump):
    """Uygulamadaki OcrLines.toText ile aynı: aynı yükseklikteki kutular soldan sağa tek satır."""
    items = []
    for line in dump.splitlines():
        p = line.split("\t", 4)
        if len(p) == 5:
            try:
                x, y, w, h = map(float, p[:4]); items.append((x, y, w, h, p[4]))
            except ValueError:
                pass
    rows = []
    for o in sorted(items, key=lambda o: o[1] + o[3] / 2):
        mid = o[1] + o[3] / 2
        if rows and any(abs((r[1] + r[3] / 2) - mid) < min(r[3], o[3]) * 0.6 for r in rows[-1]):
            rows[-1].append(o)
        else:
            rows.append([o])
    return "\n".join(" ".join(o[4] for o in sorted(r, key=lambda o: o[0])) for r in rows)

SCHEMA = {
    "type": "object", "additionalProperties": False,
    "required": ["document_type", "bank", "card_last4", "statement_date", "total_debt", "previous_balance", "transactions"],
    "properties": {
        "document_type": {"type": "string", "enum": ["card_statement", "card_recent_activity", "account_activity", "mixed_activity", "balance_summary", "other"]},
        "bank": {"type": ["string", "null"]},
        "card_last4": {"type": ["string", "null"]},
        "statement_date": {"type": ["string", "null"], "description": "Ekstre kesim tarihi YYYY-MM-DD; yoksa null"},
        "total_debt": {"type": ["string", "null"], "description": "Ekstre borcu (yalnızca ekstrede), nokta ondalık"},
        "previous_balance": {"type": ["string", "null"], "description": "Önceki ekstre bakiyesi/devir, yalnızca ekstrede"},
        "transactions": {"type": "array", "items": {
            "type": "object", "additionalProperties": False,
            "required": ["date", "description", "amount", "type", "account", "installment", "pending"],
            "properties": {
                "date": {"type": "string", "description": "YYYY-MM-DD"},
                "description": {"type": "string", "description": "İşyeri/işlem adı"},
                "amount": {"type": "string", "description": "Kart borcunu artıran pozitif (harcama, faiz, ücret, vergi); ödeme ve iade negatif. Nokta ondalık."},
                "type": {"type": "string", "enum": ["purchase", "payment", "refund", "fee", "interest", "tax", "cash_advance", "transfer", "other"]},
                "account": {"type": "string", "enum": ["credit_card", "bank_account", "unknown"]},
                "installment": {"type": ["string", "null"], "description": "ör. 3/4"},
                "pending": {"type": "boolean", "description": "Bekleyen/provizyon"},
            }}},
    },
}

PROMPT = """Aşağıda bir Türk bankasına ait belgeden çıkarılmış ham metin var: PDF ekstre metni ya da banka uygulamasının
ekran görüntüsünün OCR çıktısı. Metin bozuk olabilir (Türkçe harfler kaybolmuş, sütunlar karışmış, OCR hataları).
{overlap}Aynı tarih, açıklama ve tutarla art arda gelen satırlar AYRI işlemlerdir (ör. aynı gün iki taksi); hepsini yaz.

Görev: belgede görünen HER işlemi eksiksiz çıkar. Uydurma; görünmeyen işlem ekleme. Kurallar:
- Telefon durum çubuğu (saat, pil), menüler, sekmeler, başlıklar, toplam satırları, faiz oranı tabloları, yasal metin işlem değildir.
- "Önceki ekstre bakiyesi/devir/önceki dönem borcu" işlem değildir; ekstredeyse previous_balance'a yaz.
- İşaret: banka uygulamaları farklı gösterir. Sen her zaman şu kuralı uygula: KART BORCUNU ARTIRAN pozitif,
  azaltan (kart ödemesi, iade) negatif. Banka hesabındaki işlemlerde (vadesiz hesap) para çıkışı pozitif, girişi negatif.
- Tarihte yıl yazmıyorsa en yakın geçmiş tarihi kullan. "Ara" = Aralık, "Kas" = Kasım vb. Bugün: {today}.
- Kategori etiketleri (Market, Ulaşım, Giyim / Aksesuar, Diğer, "Kredi kartı -", "Vadesiz TL -") açıklamanın parçası değildir;
  ama hangi hesaba ait olduğunu (account) belirlemek için kullan. "(İade)" ise type=refund.
- Taksitli işlemde "(3/4)" gibi bilgiyi installment'a yaz; amount o satırda yazan tutardır.
- Türkçe harfleri kaybolmuş açıklamaları emin olduğun yerde düzelt.
Yalnızca şemaya uyan JSON döndür.

METİN:
"""

OVERLAP = """Birden çok ekran görüntüsü verildi: bunlar aynı ekranın kaydırılmış parçalarıdır ve ÖRTÜŞEBİLİR. Bir görüntünün
sonundaki satırlar sonraki görüntünün başında tekrar görünüyorsa onları YALNIZCA BİR KEZ yaz.
"""

def call(model, text, today, images=None, zdr=True):
    multi = "--- Görüntü 2 ---" in text or (images and len(images) > 1)
    prompt = PROMPT.replace("{today}", today).replace("{overlap}", OVERLAP if multi else "")
    if images:
        prompt = prompt.replace("Aşağıda bir Türk bankasına ait belgeden çıkarılmış ham metin var: PDF ekstre metni ya da banka uygulamasının\nekran görüntüsünün OCR çıktısı.",
                                "Ekte bir Türk bankasının uygulamasından alınmış ekran görüntüleri var (sırayla).")
        content = [{"type": "text", "text": prompt + (text or "(yok)")}] + [({"type": "file", "file": {"filename": "belge.pdf", "file_data": u}} if u.startswith("data:application/pdf") else {"type": "image_url", "image_url": {"url": u}}) for u in images]
    else:
        content = prompt + text
    body = {
        "model": model,
        "messages": [{"role": "user", "content": content}],
        "temperature": 0,
        "response_format": {"type": "json_schema", "json_schema": {"name": "statement", "strict": True, "schema": SCHEMA}},
        "provider": {"data_collection": "deny", "zdr": True} if zdr else {},
        "usage": {"include": True},
    }
    req = urllib.request.Request(
        "https://openrouter.ai/api/v1/chat/completions", data=json.dumps(body).encode(),
        headers={"Authorization": "Bearer " + os.environ["OPENROUTER_API_KEY"], "Content-Type": "application/json",
                 "X-Title": "Budget statement test"})
    t = time.time()
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            resp = json.load(r)
    except urllib.error.HTTPError as e:
        raise SystemExit(f"HTTP {e.code}: {e.read().decode()[:500]}")
    dt = time.time() - t
    content = resp["choices"][0]["message"]["content"]
    content = re.sub(r"^```(?:json)?|```$", "", content.strip()).strip()
    return json.loads(content), resp.get("usage", {}), dt, resp.get("provider")

def dec(s):
    try:
        return Decimal(str(s).replace(",", "")) if s not in (None, "") else None
    except InvalidOperation:
        return None

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model"); ap.add_argument("--mask-only", action="store_true")
    ap.add_argument("--ocr", action="store_true"); ap.add_argument("--combine", action="store_true")
    ap.add_argument("--name", action="append", default=[]); ap.add_argument("--out")
    ap.add_argument("--today", default=time.strftime("%Y-%m-%d"))
    ap.add_argument("--image", action="store_true", help="dosyalar PNG/JPG: görüntü olarak gönder (maskesiz)")
    ap.add_argument("--with-ocr", help="--image ile: OCR dökümlerinin klasörü; metin de eklenir")
    ap.add_argument("--no-zdr", action="store_true")
    ap.add_argument("files", nargs="+")
    a = ap.parse_args()
    if a.image:
        import base64
        def url(p):
            mime = "application/pdf" if p.lower().endswith(".pdf") else "image/png"
            return f"data:{mime};base64," + base64.b64encode(open(p, "rb").read()).decode()
        def ocr_of(p):
            if not a.with_ocr: return ""
            q = os.path.join(a.with_ocr, os.path.basename(p).rsplit(".", 1)[0] + ".ocr.txt")
            return ocr_rows(open(q, encoding="utf-8").read())
        groups = [a.files] if a.combine else [[p] for p in a.files]
        total = 0.0
        for g in groups:
            name = "+".join(os.path.basename(p).split(".")[0] for p in g)
            text = "\n\n".join(f"--- Görüntü {i+1} OCR ---\n{ocr_of(p)}" for i, p in enumerate(g)) if a.with_ocr else ""
            if a.with_ocr: text = "Cihazın OCR çıktısı (yardımcı; görüntüyle çelişirse görüntüye güven):\n" + text
            print(f"== {name}")
            data, usage, dt, prov = call(a.model, text, a.today, images=[url(p) for p in g], zdr=not a.no_zdr)
            report(a, name, data, usage, dt, prov); total += float(usage.get("cost") or 0)
        print(f"TOPLAM MALİYET ${total:.4f}"); return
    def load(p):
        t = open(p, encoding="utf-8").read()
        return mask(ocr_rows(t) if a.ocr else t, a.name)
    if a.combine:
        jobs = [("+".join(os.path.basename(p).split(".")[0] for p in a.files),
                 "\n\n".join(f"--- Görüntü {i+1} ---\n{load(p)}" for i, p in enumerate(a.files)))]
    else:
        jobs = [(os.path.basename(p).split(".")[0], load(p)) for p in a.files]
    total_cost = 0.0
    for name, text in jobs:
        print(f"== {name}")
        if a.mask_only:
            print(text); continue
        data, usage, dt, prov = call(a.model, text, a.today, zdr=not a.no_zdr)
        total_cost += float(usage.get("cost") or 0)
        report(a, name, data, usage, dt, prov)
    if not a.mask_only:
        print(f"TOPLAM MALİYET ${total_cost:.4f}")

def report(a, name, data, usage, dt, prov):
        txs = data.get("transactions", [])
        cost = float(usage.get("cost") or 0)
        line = f"   {data.get('document_type')} {data.get('bank')} *{data.get('card_last4')} işlem {len(txs)}"
        total = dec(data.get("total_debt"))
        if total is not None:
            computed = sum((dec(t["amount"]) or 0) for t in txs) + (dec(data.get("previous_balance")) or 0)
            line += f" | borç {total} hesaplanan {computed} tutuyor={abs(computed - total) < Decimal('0.05')}"
        print(line + f"  ({dt:.1f} sn, {usage.get('prompt_tokens')}+{usage.get('completion_tokens')} token, ${cost:.4f}, {prov})")
        for t in txs:
            print(f"   · {t['date']} {t['amount']:>10} {t['type']:<8} {t['account']:<12} {t.get('installment') or '':<4} {'BEKLEMEDE ' if t.get('pending') else ''}{t['description']}")
        if a.out:
            os.makedirs(a.out, exist_ok=True)
            json.dump(data, open(os.path.join(a.out, f"{name}.{a.model.replace('/', '_')}.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)

if __name__ == "__main__":
    main()
