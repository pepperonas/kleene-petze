#!/usr/bin/env python3
"""Invented demo chats and the phone-strip montage for the README / product-page screenshots.

    python3 scripts/screenshots.py demo en > demo-en.json      # import in the app on an EMULATOR
    python3 scripts/screenshots.py strip out.webp a.png b.png c.png d.png   # four 1080x2400 captures

The chats are made up; never take these pictures from a real archive. Needs Pillow for `strip`.
"""
import datetime
import hashlib
import json
import sys

# (chat, group, [(time, sender, text, flag)])   flag: "" | "deleted" | "edited"
CHATS = {
    "en": [
        ("Laura", False, [("09:41", "Laura", "Are we still on for tonight?", ""),
                          ("09:50", "Laura", "Meet you at the cinema at 8", "edited"),
                          ("09:50", "Laura", "Meet you at the cinema at 9", ""),
                          ("09:52", "Laura", "Did you get the tickets?", "")]),
        ("Jonas", False, [("09:31", "Jonas", "Can you pay back the 50 € by Friday?", "deleted"),
                          ("09:33", "Jonas", "Forget it, wrong chat 🙈", "")]),
        ("Flat share", True, [("08:40", "Mia", "Who emptied the dishwasher?", ""),
                              ("08:51", "Tom", "Not me 😇", ""),
                              ("08:58", "Mia", "Cleaning rota is on the fridge from now on", "")]),
        ("Family", True, [("07:42", "Mum", "Who's picking Grandma up from the station on Sunday?", ""),
                          ("07:48", "Lena", "I can, from 3 pm 🙋‍♀️", ""),
                          ("07:51", "Dad", "Her train gets in at 2 pm", "edited"),
                          ("07:51", "Dad", "Her train gets in at 4 pm", ""),
                          ("08:05", "Dad", "By the way, I turned the heating up again", "deleted"),
                          ("08:06", "Mum", "Dad?! 😄", ""),
                          ("08:09", "Lena", "Don't tell Mum about the cake", "deleted"),
                          ("08:12", "Dad", "I'll bring cake", "")]),
        ("Wednesday football", True, [("07:14", "Ben", "7 pm, the usual pitch?", ""), ("07:20", "Can", "I'm in", "")]),
        ("Sunshine nursery", True, [("06:55", "Ms Berg", "Please bring wellies tomorrow ☔", "")]),
    ],
    "de": [
        ("Laura", False, [("09:41", "Laura", "Bleibt es bei heute Abend?", ""),
                          ("09:50", "Laura", "Treffen um 8 am Kino", "edited"),
                          ("09:50", "Laura", "Treffen um 9 am Kino", ""),
                          ("09:52", "Laura", "Hast du die Karten?", "")]),
        ("Jonas", False, [("09:31", "Jonas", "Kannst du mir die 50 € bis Freitag zurückgeben?", "deleted"),
                          ("09:33", "Jonas", "Vergiss es, falscher Chat 🙈", "")]),
        ("WG", True, [("08:40", "Mia", "Wer hat die Spülmaschine ausgeräumt?", ""),
                      ("08:51", "Tom", "Ich nicht 😇", ""),
                      ("08:58", "Mia", "Der Putzplan hängt ab jetzt am Kühlschrank", "")]),
        ("Familie", True, [("07:42", "Mama", "Wer holt Oma am Sonntag vom Bahnhof ab?", ""),
                           ("07:48", "Lena", "Ich kann ab 15 Uhr 🙋‍♀️", ""),
                           ("07:51", "Papa", "Ihr Zug kommt um 14 Uhr an", "edited"),
                           ("07:51", "Papa", "Ihr Zug kommt um 16 Uhr an", ""),
                           ("08:05", "Papa", "Ich hab übrigens die Heizung wieder hochgedreht", "deleted"),
                           ("08:06", "Mama", "Papa?! 😄", ""),
                           ("08:09", "Lena", "Sagt Mama nichts vom Kuchen", "deleted"),
                           ("08:12", "Papa", "Ich bringe Kuchen mit", "")]),
        ("Mittwochsfußball", True, [("07:14", "Ben", "19 Uhr, wie immer?", ""), ("07:20", "Can", "Bin dabei", "")]),
        ("Kita Sonnenschein", True, [("06:55", "Frau Berg", "Bitte morgen Gummistiefel mitgeben ☔", "")]),
    ],
}


def demo(lang):
    today = datetime.date.today()
    rows = []
    for chat, group, messages in CHATS[lang]:
        for n, (clock, sender, text, flag) in enumerate(messages):
            t = datetime.datetime.combine(today, datetime.time.fromisoformat(clock))
            ms = int(t.timestamp() * 1000) + n
            rows.append(dict(
                id=hashlib.sha256(f"demo|{lang}|{chat}|{n}".encode()).hexdigest(), pkg="com.whatsapp",
                app="WhatsApp", chatKey=f"demo-{chat}", chat=chat, sender=sender, group=group, text=text,
                time=ms, captured=ms, deleted=flag == "deleted", edited=flag == "edited"))
    # the importer reads one message per line
    print('{\n"format": "kleene-petze",\n"version": 1,\n"exported": "%sT10:15:00Z",\n"count": %d,\n"messages": ['
          % (today, len(rows)))
    for i, r in enumerate(rows):
        print(("," if i else "") + json.dumps(r, ensure_ascii=False, separators=(",", ":")))
    print("]\n}")


def strip(out, shots):
    from PIL import Image, ImageDraw
    k = 2                                        # supersampling
    w, h, pw, ph, bezel = 2400, 1341, 520, 1116, 14
    img = Image.new("RGBA", (w * k, h * k), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle((0, 0, w * k - 1, h * k - 1), 54 * k, fill="#0D1528")
    gap = (w - 4 * pw) / 5
    for i, path in enumerate(shots):
        x, y = round((gap + i * (pw + gap)) * k), (h - ph) // 2 * k
        d.rounded_rectangle((x, y, x + pw * k, y + ph * k), 68 * k, fill="#1B2745", outline="#2C3B60", width=3 * k)
        sw, sh = (pw - 2 * bezel) * k, (ph - 2 * bezel) * k
        s = Image.open(path).convert("RGB").resize((sw, sh), Image.LANCZOS)
        mask = Image.new("L", (sw, sh), 0)
        ImageDraw.Draw(mask).rounded_rectangle((0, 0, sw - 1, sh - 1), 55 * k, fill=255)
        img.paste(s, (x + bezel * k, y + bezel * k), mask)
    img = img.resize((w, h), Image.LANCZOS)
    img.save(out, quality=88, method=6) if out.endswith(".webp") else img.save(out)


if __name__ == "__main__":
    if sys.argv[1:2] == ["demo"] and len(sys.argv) == 3:
        demo(sys.argv[2])
    elif sys.argv[1:2] == ["strip"] and len(sys.argv) == 7:
        strip(sys.argv[2], sys.argv[3:])
    else:
        sys.exit(__doc__)
