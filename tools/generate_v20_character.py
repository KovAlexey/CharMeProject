"""Build a portable manual-sheet exercise with original personal notes, no book excerpts."""
import json
from copy import deepcopy
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
preset = json.loads((root / "shared/src/commonMain/composeResources/files/v20-compact.json").read_text(encoding="utf-8"))


def empty(field):
    if "defaultValue" in field:
        return deepcopy(field["defaultValue"])
    return {"TEXT": {"text": ""}, "INTEGER": {"number": field.get("min", 0)},
            "LIST": {"entries": []}}[field["type"]]


def entry(key, title, description, **values):
    return dict(id=key, title=title, description=description, values=values)


values = {field["id"]: empty(field) for section in preset["sections"] for field in section["fields"]}
for key, value in dict(player="Тестовый игрок", chronicle="Ночной маршрут", clan="Тремер",
                       concept="Архивист", nature="Исследователь", demeanor="Наблюдатель",
                       biography="Анна ищет пропавший дневник городского архивиста.",
                       path_name="Человечность").items():
    values[key] = dict(text=value)
for key, value in dict(generation=13, strength=2, dexterity=3, stamina=2, charisma=2,
                       manipulation=3, appearance=2, perception=3, intelligence=3, wits=2,
                       alertness=2, athletics=1, awareness=2, stealth=2, drive=1,
                       investigation=3, occult=3, academics=2, conscience=3,
                       self_control=3, courage=3, humanity=6, willpower_max=5,
                       willpower=3, blood_max=10, blood=7, experience=4, experience_total=9).items():
    values[key] = dict(number=value)
values["disciplines"] = dict(entries=[
    entry("discipline_a", "Тауматургия", "Личная заметка: уточнить применение с ведущим.", rating=dict(number=2)),
    entry("discipline_b", "Тауматургия", "Второй одноимённый элемент для проверки независимого редактирования.", rating=dict(number=1))])
values["paths"] = dict(entries=[entry("path_a", "Учебный путь", "Название для теста интерфейса.", rating=dict(number=1))])
values["rituals"] = dict(entries=[entry("ritual_a", "Встреча в архиве", "Личная заметка о подготовке сцены.", detail=dict(text="Обсудить с ведущим"))])
values["backgrounds"] = dict(entries=[entry("background_a", "Контакты", "Знакомая в архиве.", rating=dict(number=2))])
values["equipment"] = dict(entries=[entry("equipment_a", "Блокнот", "Записи о маршрутах.", detail=dict(text="Во внутреннем кармане"))])
values["health"]["entries"][1]["values"]["damage"] = dict(text="Ударное")
values["health"]["entries"][2]["values"]["damage"] = dict(text="Летальное")
character = dict(id="v20-manual-example", name="Анна — ручной пример", presetId=preset["id"],
                 presetVersion=preset["version"], values=values, automation=False,
                 notes="После встречи: кровь 7/10, сила воли 3/5. Получено 9 опыта, доступно 4.\n" +
                       "Это упражнение интерфейса, распределение очков не проверялось.")
content = dict(presets=[preset], characters=[character])
output = root / "examples/v20-manual-character.charlist"
output.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
    for name, data in {"manifest.json": dict(formatVersion=1, kind="CHARACTER", application="CharList"),
                       "library.json": content}.items():
        info = zipfile.ZipInfo(name, date_time=(2026, 12, 27, 0, 0, 0))
        archive.writestr(info, json.dumps(data, ensure_ascii=False, indent=2) + "\n", compress_type=zipfile.ZIP_DEFLATED)
print(output)
