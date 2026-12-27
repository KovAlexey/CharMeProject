"""Build a second, system-independent declarative UI example from Expedition's schema."""
import json
from pathlib import Path

root = Path(__file__).resolve().parents[1]
preset = json.loads((root / "examples/expedition.json").read_text(encoding="utf-8"))
preset.update(version=2, formatVersion=2, name="Экспедиция — декларативный интерфейс", startPageId="overview")
preset["pages"] = [
    dict(id="overview", title="Обзор экспедиции", sectionIds=[], template="OVERVIEW"),
    dict(id="stats-page", title="Показатели", sectionIds=["stats"], order=1),
    dict(id="inventory-page", title="Рюкзак", sectionIds=["inventory"], order=2, includeNotes=True),
    dict(id="dashboard", title="В пути", sectionIds=[], template="DASHBOARD", order=3),
]
def bound(id, type, field, **kwargs):
    return dict(id=id, type=type, binding=field, **kwargs)
preset["layout"] = dict(
    characterPanel=dict(subtitle=["spirit"], resources=["energy"]),
    rollDice=dict(pool="0", sides=10, difficulty=6),
    themes=[dict(id="forest", name="Лес", primary="#A0CFA7", background="#14201A", surface="#203029")],
    pages=[
        dict(pageId="overview", components=[dict(id="overview-grid", type="GRID", children=[
            bound("energy-counter", "COUNTER", "energy", operational=True),
            bound("energy-progress", "PROGRESS_BAR", "energy"),
            bound("strength-overview", "RATING", "strength"),
            bound("spirit-overview", "NUMBER_FIELD", "spirit"),
        ])]),
        dict(pageId="stats-page", components=[dict(id="stats-tabs", type="TABS", children=[
            dict(id="physical-tab", type="COLUMN", label="Тело", children=[bound("strength-sheet", "RATING", "strength")]),
            dict(id="mental-tab", type="EXPANDABLE_SECTION", label="Дух", children=[bound("spirit-sheet", "COUNTER", "spirit")]),
        ])]),
        dict(pageId="inventory-page", components=[bound("items-table", "DATA_TABLE", "items", sort="title")]),
        dict(pageId="dashboard", components=[bound("energy-dashboard", "COUNTER", "energy", operational=True),
            dict(id="dashboard-actions", type="ACTION_GROUP", label="Действия")]),
    ],
)
path = root / "examples/expedition-ui.json"
path.write_text(json.dumps(preset, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(path)
