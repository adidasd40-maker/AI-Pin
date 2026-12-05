#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
prepare_gigaam_v4.py — подготовка GigaAM v4 для sherpa-onnx.

ЗАЧЕМ. Файлы istupakov/gigaam-v4-onnx не содержат metadata_props, которые
sherpa-onnx требует при загрузке (vocab_size, model_type, is_giga_am и др.).
Без них загрузчик падает: 'vocab_size' does not exist in the metadata.
Кроме того, модель двухголовая (E2E и RAW), а sherpa ожидает один выход log_probs.

ЧТО ДЕЛАЕТ СКРИПТ (только над КОПИЕЙ, оригинал не трогается):
  1. Загружает исходный ONNX.
  2. Проверяет структуру графа: входы, выходы, размерности, opset.
  3. Оставляет выбранную голову как единственный выход и переименовывает
     узел-производитель, иначе ORT скажет «Graph output does not exist».
  4. Добавляет metadata_props, значения которых берутся из двух источников:
       - config.json самой модели (model_type, version, subsampling_factor,
         features_size);
       - официального скрипта экспорта sherpa-onnx для GigaAM v3
         (export-onnx-ctc-v3-punct.py): имена ключей и их формат.
  5. Проверяет результат: onnx.checker, наличие обязательных ключей,
     размерности выходов, соответствие словаря числу классов.
  6. Сохраняет подготовленный файл и печатает отчёт.

ЗАПУСК:
  python prepare_gigaam_v4.py --src v4_ctc.int8.onnx --tokens v4_ctc_e2e_vocab.txt \
         --head e2e --out v4_e2e_sherpa.onnx

ИСПОЛЬЗОВАНИЕ В ANDROID — см. раздел «Портативность» в конце файла.
"""
from __future__ import annotations

import argparse
import json
import os
import sys

import onnx


# --------------------------------------------------------------------------
# Источники значений метаданных
# --------------------------------------------------------------------------
# 1) config.json модели GigaAM v4 (istupakov/gigaam-v4-onnx):
#    {"model_type":"gigaam","version":"v4","features_size":64,
#     "subsampling_factor":4,"max_tokens_per_step":10}
# 2) Официальный скрипт экспорта sherpa-onnx для GigaAM v3
#    (csukuangfj/sherpa-onnx-nemo-ctc-punct-giga-am-v3-russian-2025-12-16/
#     export-onnx-ctc-v3-punct.py) — задаёт обязательный набор ключей:
#    vocab_size, normalize_type, subsampling_factor, model_type, version,
#    model_author, license, language, comment, is_giga_am.
#    Ключ is_giga_am=1 — признак, по которому sherpa выбирает путь GigaAM.
# 3) vocab_size == число строк словаря == последняя размерность выхода модели.
#    Значение НЕ подбирается: оно проверяется по словарю и по выходному тензору.

REQUIRED_KEYS = (
    "vocab_size",
    "model_type",
    "is_giga_am",
    "subsampling_factor",
    "normalize_type",
    "version",
)

# Размерность входа признаков у GigaAM всегда 64 (features_size в config.json).
EXPECTED_FEATURE_DIM = 64


def die(msg: str) -> None:
    print(f"ОШИБКА: {msg}", file=sys.stderr)
    sys.exit(1)


def shape_dims(value_info) -> list:
    """Размерности тензора как список: числа или имена символов."""
    out = []
    for d in value_info.type.tensor_type.shape.dim:
        out.append(d.dim_value if d.dim_value else (d.dim_param or "?"))
    return out


def describe(model: onnx.ModelProto) -> dict:
    """Снимок структуры графа — до и после преобразования."""
    return {
        "opset": [(o.domain or "ai.onnx", o.version) for o in model.opset_import],
        "inputs": {i.name: shape_dims(i) for i in model.graph.input},
        "outputs": {o.name: shape_dims(o) for o in model.graph.output},
        "nodes": len(model.graph.node),
        "metadata": {p.key: p.value for p in model.metadata_props},
    }


def producer_of(model: onnx.ModelProto, tensor: str):
    """Узел, который производит указанный тензор."""
    for node in model.graph.node:
        if tensor in node.output:
            return node
    return None


def check_graph_integrity(model: onnx.ModelProto) -> None:
    """Проверяет, что все входы узлов определены графом или это константы."""
    defined = set(i.name for i in model.graph.input)
    for init in model.graph.initializer:
        defined.add(init.name)
    for node in model.graph.node:
        for name in node.input:
            if name and name not in defined:
                die(f"узел {node.name} требует несуществующий тензор {name}")
        for name in node.output:
            defined.add(name)


def prepare(
    src: str,
    tokens: str,
    head: str,
    out: str,
    language: str = "Russian",
    comment: str | None = None,
) -> dict:
    # Защита от перезаписи источника — ПЕРВЫМ делом, до любых операций.
    if os.path.abspath(out) == os.path.abspath(src):
        die("нельзя перезаписывать исходный файл — укажите другой --out")

    print(f"[1/7] читаю исходную модель: {src}")
    if not os.path.exists(src):
        die(f"нет файла {src}")
    model = onnx.load(src, load_external_data=False)
    before = describe(model)
    print(f"      узлов: {before['nodes']}, opset: {before['opset']}")
    print(f"      входы:  {before['inputs']}")
    print(f"      выходы: {before['outputs']}")

    # ---- [2/7] проверка структуры исходной модели ----
    print("[2/7] проверяю структуру исходной модели")
    feats = before["inputs"].get("features")
    if feats is None:
        die("нет входа 'features'")
    if len(feats) != 3 or str(feats[1]) != str(EXPECTED_FEATURE_DIM):
        die(f"вход 'features' должен быть [batch, {EXPECTED_FEATURE_DIM}, seq], получено {feats}")
    check_graph_integrity(model)

    # ---- [3/7] выбор головы ----
    print(f"[3/7] выбираю голову: {head}")
    wanted = [o for o in model.graph.output if head in o.name]
    if len(wanted) == 0 and len(before["outputs"]) == 1 and "log_probs" in before["outputs"]:
        # Файл уже подготовлен раньше: единственный выход log_probs и метаданные на месте.
        existing = before["metadata"]
        if existing.get("is_giga_am") == "1":
            print("      модель уже подготовлена (один выход log_probs, метаданные есть)")
            print("      преобразование не требуется — копирую без изменений")
            import shutil
            shutil.copyfile(src, out)
            print(f"\nГОТОВО: {out} (без изменений)")
            return {"before": before, "after": before, "num_classes": int(existing.get("vocab_size", 0))}
    if len(wanted) != 1:
        die(f"выход с '{head}' в имени не найден однозначно: {before['outputs']}")
    target = wanted[0]
    num_classes = int(target.type.tensor_type.shape.dim[-1].dim_value)
    if num_classes <= 0:
        die("не удалось определить число классов у выбранного выхода")
    print(f"      выход: {target.name}, классов: {num_classes}")

    # ---- [4/7] сверка со словарём ----
    print(f"[4/7] сверяю со словарём: {tokens}")
    if not os.path.exists(tokens):
        die(f"нет файла словаря {tokens}")
    with open(tokens, "r", encoding="utf-8") as f:
        lines = [ln for ln in f.read().splitlines() if ln.strip()]
    print(f"      строк в словаре: {len(lines)}")
    if len(lines) != num_classes:
        die(
            f"словарь не соответствует выходу модели: {len(lines)} строк против "
            f"{num_classes} классов. Проверьте, что словарь от этой же головы.",
        )
    # Проверяем, что индексы в словаре идут 0..N-1 без пропусков
    idx = []
    for ln in lines:
        parts = ln.rsplit(" ", 1)
        if len(parts) != 2 or not parts[1].isdigit():
            die(f"строка словаря в неверном формате: {ln!r}")
        idx.append(int(parts[1]))
    if idx != list(range(len(lines))):
        die("индексы словаря не являются последовательностью 0..N-1")
    print("      словарь корректен: индексы 0..N-1 без пропусков")

    # ---- [5/7] правка выходов графа ----
    print("[5/7] оставляю один выход и переименовываю узел-производитель")
    keep_name = target.name
    for o in list(model.graph.output):
        if o.name != keep_name:
            model.graph.output.remove(o)
            print(f"      убран выход: {o.name}")

    node = producer_of(model, keep_name)
    if node is None:
        die(f"не найден узел, производящий {keep_name}")
    old_name = keep_name
    # Переименовываем выход САМОГО УЗЛА, а не только описание выхода:
    # Output описал только в graph.output, но вершина должна производить это имя.
    for i, name in enumerate(node.output):
        if name == old_name:
            node.output[i] = "log_probs"
    target.name = "log_probs"
    print(f"      узел {node.op_type}({node.name}): {old_name} -> log_probs")
    print("      остальные узлы не удалены: энкодер общий для обеих голов")

    # ---- [6/7] метаданные ----
    print("[6/7] добавляю metadata_props")
    meta = {
        # из config.json модели
        "model_type": "EncDecCTCModel",   # формат NeMo CTC, который понимает sherpa
        "version": "1",
        "subsampling_factor": "4",        # config.json: subsampling_factor
        "normalize_type": "",             # пусто, как в официальном экспорте v3
        # из словаря и выходного тензора (не подбирается — сверено выше)
        "vocab_size": str(num_classes),
        # признак GigaAM для sherpa (официальный экспорт v3)
        "is_giga_am": "1",
        # прочие сведения официального экспорта v3
        "model_author": "https://github.com/salute-developers/GigaAM",
        "license": "https://github.com/salute-developers/GigaAM/blob/main/LICENSE",
        "language": language,
        "comment": comment or f"GigaAM v4 {head} head, prepared for sherpa-onnx",
    }
    while len(model.metadata_props):
        model.metadata_props.pop()
    for k, v in meta.items():
        p = model.metadata_props.add()
        p.key = k
        p.value = str(v)
    for k, v in meta.items():
        print(f"      {k} = {v!r}")

    # ---- [7/7] проверка результата ----
    print("[7/7] проверяю результат")
    onnx.checker.check_model(model, full_check=False)
    print("      onnx.checker: OK")
    after = describe(model)
    missing = [k for k in REQUIRED_KEYS if k not in after["metadata"]]
    if missing:
        die(f"не хватает обязательных метаданных: {missing}")
    if len(after["outputs"]) != 1:
        die(f"должен остаться ровно один выход, получено {after['outputs']}")
    out_dims = list(after["outputs"].values())[0]
    if int(out_dims[-1]) != num_classes:
        die(f"размерность выхода изменилась: {out_dims}")
    print(f"      выход: {out_dims}")
    onnx.save(model, out)
    size_mb = os.path.getsize(out) / 1048576
    print(f"\nГОТОВО: {out} ({size_mb:.1f} МБ)")
    return {"before": before, "after": after, "num_classes": num_classes}


def main() -> None:
    ap = argparse.ArgumentParser(description="Подготовка GigaAM v4 для sherpa-onnx")
    ap.add_argument("--src", required=True, help="исходный .onnx (не изменяется)")
    ap.add_argument("--tokens", required=True, help="словарь от той же головы")
    ap.add_argument("--head", default="e2e", choices=["e2e", "raw"],
                    help="e2e — с пунктуацией (146 классов), raw — без (61)")
    ap.add_argument("--out", required=True, help="куда сохранить подготовленную копию")
    ap.add_argument("--language", default="Russian")
    args = ap.parse_args()
    info = prepare(args.src, args.tokens, args.head, args.out, args.language)
    print(json.dumps({"classes": info["num_classes"]}, ensure_ascii=False))


if __name__ == "__main__":
    main()


# ==========================================================================
# ПОРТАТИВНОСТЬ: можно ли это делать на Android?
# ==========================================================================
# Скрипт использует библиотеку onnx (Python) — на Android её нет и она тяжёлая
# (~50 МБ вместе с protobuf). Ставить её в приложение ради правки метаданных
# нецелесообразно.
#
# Что реально требуется на телефоне:
#   1. Изменить 10 полей metadata_props.
#   2. Переименовать один строковый выход у одного узла (LogSoftmax).
#
# Это правки в protobuf-структуре ModelProto, без пересчёта графа.
# Варианты без onnx:
#   а) Готовый файл. Подготовить модель на компьютере и раздавать её как есть
#      (размер тот же 235 МБ). Проще всего и меньше риска.
#   б) Лёгкий патчер на Kotlin + protobuf-lite (~1.5 МБ): разобрать ModelProto,
#      заменить metadata_props и одно имя выхода узла, собрать обратно.
#      Требует аккуратной работы с protobuf и проверки контрольной суммы.
#   в) Патч «на месте» без пересборки: в ONNX строки хранятся в protobuf как
#      «длина + байты». Замену имени выхода можно сделать побайтово, если новое
#      имя не длиннее старого; для metadata_props так не выйдет — их надо
#      добавлять в граф, а не только переименовывать.
#
# Рекомендация: вариант (а) — распространять подготовленный файл, а в приложении
# проверять SHA-256 и структуру через уже подключённый sherpa-onnx. Тогда
# на телефоне не нужна ни onnx, ни собственная правка protobuf.
