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
preset = dict(id="vampire-v20", version=1, name="Vampire: The Masquerade V20", formatVersion=1,
              sections=sections, catalog=catalog)
path = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources/files/v20.json"
path.parent.mkdir(parents=True, exist_ok=True)
path.write_text(json.dumps(preset, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(path)
