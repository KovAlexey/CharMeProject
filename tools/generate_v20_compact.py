"""Publish V20 v3 presentation; preserve every field and the immutable v2 resource."""
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
resources = root / "shared/src/commonMain/composeResources/files"
preset = json.loads((resources / "v20-pages.json").read_text(encoding="utf-8"))
preset["version"] = 3


def rating(key, prefix):
    return dict(id=f"{prefix}_{key}", type="RATING", binding=key, layout=dict(padding=0))


def group(key, label, fields, prefix):
    return dict(id=f"{prefix}_{key}", type="SECTION", label=label, layout=dict(padding=0),
                children=[dict(id=f"{prefix}_{key}_divider", type="DIVIDER", layout=dict(padding=0))] +
                         [rating(field, prefix) for field in fields])


attributes = [
    ("physical", "Физические", ["strength", "dexterity", "stamina"]),
    ("social", "Социальные", ["charisma", "manipulation", "appearance"]),
    ("mental", "Ментальные", ["perception", "intelligence", "wits"]),
]
abilities = [(key, label, [field["id"] for section in preset["sections"] if section["id"] == key for field in section["fields"]])
             for key, label in [("talents", "Таланты"), ("skills", "Навыки"), ("knowledges", "Познания")]]


def grid(key, groups):
    return dict(id=key, type="GRID", layout=dict(padding=0, columns=3),
                children=[group(group_id, label, fields, key) for group_id, label, fields in groups])


layouts = preset["layout"]["pages"]
layouts.append(dict(pageId="attributes_page", components=[grid("attributes", attributes)]))
for key, label, fields in abilities:
    layouts.append(dict(pageId=f"{key}_page", components=[group(key, label, fields, f"page_{key}")]))
virtues = next(section for section in preset["sections"] if section["id"] == "virtues")
layouts.append(dict(pageId="virtues_page", components=[group("virtues", "Добродетели", [field["id"] for field in virtues["fields"]], "page_virtues")]))
preset["pages"].append(dict(id="traits_page", title="Характеристики", sectionIds=[], categoryId="main_menu", order=-2))
layouts.append(dict(pageId="traits_page", components=[
    dict(id="traits_attributes_title", type="LABEL", label="Атрибуты", layout=dict(padding=0)),
    grid("traits_attributes", attributes),
    dict(id="traits_abilities_title", type="LABEL", label="Способности", layout=dict(padding=0)),
    grid("traits_abilities", abilities),
]))
preset["startPageId"] = "traits_page"
output = resources / "v20-compact.json"
output.write_text(json.dumps(preset, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(output)
