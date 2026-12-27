"""Regenerate the bundled structural preset; no copyrighted rulebook descriptions."""
import json
from pathlib import Path


def text(key, label, multiline=False):
    return dict(id=key, label=label, type="TEXT", widget="MULTILINE" if multiline else "TEXT")


def number(key, label, maximum=10, widget="DOTS", minimum=0):
    return dict(id=key, label=label, type="INTEGER", widget=widget, min=minimum, max=maximum)


def listing(key, label, ranked=True):
    return dict(id=key, label=label, type="LIST", widget="LIST",
                children=[number("rating", "Уровень", 10)] if ranked else [text("detail", "Сведения", True)])


health = listing("health", "Здоровье: уровни и повреждения", False)
health["children"] = [dict(id="damage", label="Повреждение", type="CHOICE", widget="STATES",
                           options=["Нет", "Ударное", "Летальное", "Аггравированное"])]
health["defaultValue"] = dict(entries=[dict(id=f"health_{i}", title=title,
    values={"damage": dict(text="Нет")}) for i, title in enumerate([
        "Здоров", "Задет", "Легко ранен", "Ранен", "Тяжело ранен", "Искалечен", "Обездвижен"])])
sections = [
    dict(id="identity", title="Персонаж", fields=[
        text("player", "Игрок"), text("chronicle", "Хроника"), text("clan", "Клан"),
        number("generation", "Поколение", 20, "NUMBER"), text("nature", "Натура"),
        text("demeanor", "Маска"), text("concept", "Концепция"), text("sire", "Сир"),
        text("biography", "Биография", True)]),
    dict(id="attributes", title="Атрибуты", fields=[number(k, v) for k, v in [
        ("strength", "Сила"), ("dexterity", "Ловкость"), ("stamina", "Выносливость"),
        ("charisma", "Харизма"), ("manipulation", "Манипулирование"), ("appearance", "Внешность"),
        ("perception", "Восприятие"), ("intelligence", "Интеллект"), ("wits", "Сообразительность")]]),
    dict(id="talents", title="Способности · Таланты", fields=[number(k, v) for k, v in [
        ("alertness", "Бдительность"), ("athletics", "Атлетика"), ("awareness", "Осведомлённость"),
        ("brawl", "Драка"), ("empathy", "Эмпатия"), ("expression", "Экспрессия"),
        ("intimidation", "Запугивание"), ("leadership", "Лидерство"), ("streetwise", "Знание улиц"),
        ("subterfuge", "Хитрость")]]),
    dict(id="skills", title="Способности · Навыки", fields=[number(k, v) for k, v in [
        ("animal_ken", "Знание животных"), ("crafts", "Ремесло"), ("drive", "Вождение"),
        ("etiquette", "Этикет"), ("firearms", "Стрельба"), ("larceny", "Кража"),
        ("melee", "Фехтование"), ("performance", "Исполнение"), ("stealth", "Скрытность"),
        ("survival", "Выживание")]]),
    dict(id="knowledges", title="Способности · Познания", fields=[number(k, v) for k, v in [
        ("academics", "Академические знания"), ("computer", "Компьютер"), ("finance", "Финансы"),
        ("investigation", "Расследование"), ("law", "Закон"), ("medicine", "Медицина"),
        ("occult", "Оккультизм"), ("politics", "Политика"), ("science", "Наука"),
        ("technology", "Технология")]]),
    dict(id="disciplines", title="Дисциплины", fields=[
        listing("disciplines", "Изученные дисциплины"), listing("paths", "Пути"), listing("rituals", "Ритуалы", False)]),
    dict(id="advantages", title="Преимущества", fields=[listing("backgrounds", "Дополнения"),
        listing("merits", "Достоинства"), listing("flaws", "Недостатки"),
        number("conscience", "Совесть / Убеждённость"), number("self_control", "Самоконтроль / Инстинкт"),
        number("courage", "Смелость")]),
    dict(id="resources", title="Состояние и ресурсы", fields=[
        text("path_name", "Человечность / Путь"), number("humanity", "Значение человечности / пути"),
        number("willpower_max", "Постоянная сила воли"), number("willpower", "Текущая сила воли", 10, "RESOURCE"),
        number("blood_max", "Максимальный запас крови", 100, "NUMBER"),
        number("blood", "Текущий запас крови", 100, "RESOURCE"),
        health,
        number("experience", "Доступный опыт", 1000000, "NUMBER"),
        number("experience_total", "Полученный опыт", 1000000, "NUMBER")]),
    dict(id="possessions", title="Имущество", fields=[listing("equipment", "Снаряжение", False),
        listing("weapons", "Оружие", False), listing("contacts", "Связи и персонажи", False)]),
]
catalog = [dict(id="thaumaturgy", fieldId="disciplines", title="Тауматургия", aliases=["Thaumaturgy"])]
original = {section["id"]: section for section in sections}
def split_section(old_id, new_id, title, field_ids):
    return dict(id=new_id, title=title, previousSectionIds=[old_id],
                fields=[field for field in original[old_id]["fields"] if field["id"] in field_ids])

sections = [
    split_section("identity", "identity_details", "Сведения о персонаже", {f["id"] for f in original["identity"]["fields"]} - {"biography"}),
    split_section("identity", "biography", "Биография", {"biography"}),
    original["attributes"], original["talents"], original["skills"], original["knowledges"],
    split_section("disciplines", "learned_disciplines", "Дисциплины", {"disciplines"}),
    split_section("disciplines", "paths", "Пути", {"paths"}),
    split_section("disciplines", "rituals", "Ритуалы", {"rituals"}),
    split_section("advantages", "backgrounds", "Дополнения", {"backgrounds"}),
    split_section("advantages", "merits_flaws", "Достоинства и недостатки", {"merits", "flaws"}),
    split_section("advantages", "virtues", "Добродетели", {"conscience", "self_control", "courage"}),
    split_section("resources", "status", "Здоровье и ресурсы", {f["id"] for f in original["resources"]["fields"]} - {"experience", "experience_total"}),
    split_section("resources", "experience", "Опыт", {"experience", "experience_total"}),
    original["possessions"],
]
groups = [
    ("main_menu", "Основное", [("identity", "Сведения о персонаже", ["identity_details"]), ("biography_page", "Биография", ["biography"])]),
    ("attributes_menu", "Атрибуты", [("attributes_page", "Атрибуты", ["attributes"])]),
    ("abilities_menu", "Способности", [("talents_page", "Таланты", ["talents"]), ("skills_page", "Навыки", ["skills"]), ("knowledges_page", "Познания", ["knowledges"])]),
    ("disciplines_menu", "Дисциплины", [("disciplines_page", "Изученные дисциплины", ["learned_disciplines"]), ("paths_page", "Пути", ["paths"]), ("rituals_page", "Ритуалы", ["rituals"])]),
    ("advantages_menu", "Преимущества", [("backgrounds_page", "Дополнения", ["backgrounds"]), ("merits_page", "Достоинства и недостатки", ["merits_flaws"]), ("virtues_page", "Добродетели", ["virtues"])]),
    ("state_menu", "Состояние", [("status_page", "Здоровье и ресурсы", ["status"]), ("experience_page", "Опыт", ["experience"])]),
    ("inventory_menu", "Имущество и заметки", [("possessions_page", "Имущество", ["possessions"]), ("notes_page", "Заметки", [])]),
]
pages = [dict(id=page_id, title=title, sectionIds=section_ids, categoryId=category_id,
              order=index, includeNotes=page_id == "notes_page")
         for category_id, _, group in groups for index, (page_id, title, section_ids) in enumerate(group)]
pages += [dict(id="overview_page", title="Обзор", sectionIds=[], categoryId="main_menu", order=-1, template="OVERVIEW"),
          dict(id="dashboard_page", title="Игровая панель", sectionIds=[], categoryId="state_menu", order=3, template="DASHBOARD")]
def resource_component(component_id, binding):
    return dict(id=component_id, type="COUNTER", binding=binding, operational=True)
layout = dict(characterPanel=dict(subtitle=["clan", "generation"], resources=["blood", "willpower"]),
              pages=[dict(pageId="overview_page", components=[dict(id="overview_resources", type="GRID", label="Ресурсы",
                     children=[resource_component("overview_blood", "blood"), resource_component("overview_willpower", "willpower")])]),
                     dict(pageId="dashboard_page", components=[dict(id="dashboard_resources", type="GRID", label="Ресурсы",
                     children=[resource_component("dashboard_blood", "blood"), resource_component("dashboard_willpower", "willpower")])])])
preset = dict(id="vampire-v20", version=2, name="Vampire: The Masquerade V20", formatVersion=2,
              sections=sections, catalog=catalog, pages=pages, layout=layout,
              menuCategories=[dict(id=key, title=title, order=index) for index, (key, title, _) in enumerate(groups)],
              startPageId="identity")
path = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources/files/v20-pages.json"
path.parent.mkdir(parents=True, exist_ok=True)
path.write_text(json.dumps(preset, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(path)
