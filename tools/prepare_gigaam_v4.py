#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
prepare_gigaam_v4.py — подготовка GigaAM v4 для sherpa-onnx.

ЗАЧЕМ. Файлы istupakov/gigaam-v4-onnx не содержат metadata_props, которые
sherpa-onnx требует при загрузке (vocab_size, model_type, is_giga_am и др.).
Без них загрузчик падает: 'vocab_size' does not exist in the metadata.
Кроме того модель двухголовая (E2E и RAW), а sherpa ожидает один выход log_probs.

ЧТО ДЕЛАЕТ (только над КОПИЕЙ, оригинал не трогается):
  1. Проверяет структуру исходного графа (входы, выходы, размерности, opset).
  2. Выбирает голову (e2e — с пунктуацией, raw — без) и строго сверяет её
     с ожидаемым числом классов: e2e = 146, raw = 61.
  3. Проверяет словарь: число строк == числа классов, индексы 0..N-1 без
     пропусков и дублей, токены не повторяются, <blk> на последнем индексе.
  4. Оставляет выбранную голову единственным выходом log_probs, переименовывая
     выход самого узла-производителя (иначе ORT: «Graph output does not exist»).
  5. Добавляет metadata_props (источники значений — в комментариях).
  6. Сохраняет во ВРЕМЕННЫЙ файл, проверяет через onnx.checker и только потом
     атомарно переносит на место. Исходник неприкосновенен.
  7. Если вход уже подготовлен — сверяет его с запрошенной головой и словарём.
     При несоответствии завершается с понятной ошибкой.

ЗАПУСК:
  python prepare_gigaam_v4.py --src v4_ctc.int8.onnx \
      --tokens gigaam_v4_e2e_vocab.txt --head e2e --out v4_e2e_sherpa.onnx
"""
from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import sys
import tempfile

import onnx


# --------------------------------------------------------------------------
# Что мы ждём от каждой головы. Значения взяты из самой модели, не подобраны:
#   E2E  -> выход e2e_log_probs имеет последнюю размерность 146,
#           словарь v4_ctc_e2e_vocab.txt содержит 146 строк;
#   RAW  -> выход raw_log_probs имеет размерность 61,
#           словарь v4_ctc_vocab.txt содержит 61 строку.
# --------------------------------------------------------------------------
HEADS = {
    "e2e": {"output": "e2e_log_probs", "classes": 146, "has_punctuation": True},
    "raw": {"output": "raw_log_probs", "classes": 61, "has_punctuation": False},
}

# Обязательные ключи метаданных — из официального экспорта sherpa-onnx для
# GigaAM v3 (export-onnx-ctc-v3-punct.py).
REQUIRED_KEYS = (
    "vocab_size",
    "model_type",
    "is_giga_am",
    "subsampling_factor",
    "normalize_type",
    "version",
)

EXPECTED_FEATURE_DIM = 64   # features_size в config.json модели
BLANK_TOKEN = "<blk>"       # последний токен в словарях GigaAM


def die(msg: str) -> None:
    print(f"ОШИБКА: {msg}", file=sys.stderr)
    sys.exit(1)


def logger(name: str, head: str) -> None:
    print(f"      модель уже подготовлена, сверяю с головой '{head}'")
    return name


def shape_dims(value_info) -> list:
    out = []
    for d in value_info.type.tensor_type.shape.dim:
        out.append(d.dim_value if d.dim_value else (d.dim_param or "?"))
    return out


def describe(model: onnx.ModelProto) -> dict:
    return {
        "opset": [(o.domain or "ai.onnx", o.version) for o in model.opset_import],
        "inputs": {i.name: shape_dims(i) for i in model.graph.input},
        "outputs": {o.name: shape_dims(o) for o in model.graph.output},
        "nodes": len(model.graph.node),
        "metadata": {p.key: p.value for p in model.metadata_props},
    }


def producer_of(model: onnx.ModelProto, tensor: str):
    for node in model.graph.node:
        if tensor in node.output:
            return node
    return None


def check_graph_integrity(model: onnx.ModelProto) -> None:
    defined = set(i.name for i in model.graph.input)
    for init in model.graph.initializer:
        defined.add(init.name)
    for node in model.graph.node:
        for name in node.input:
            if name and name not in defined:
                die(f"узел {node.name} требует несуществующий тензор {name}")
        for name in node.output:
            defined.add(name)


def load_vocab(path: str, expected_classes: int, head: str) -> list[str]:
    """Строгая проверка словаря: количество, индексы, дубли, <blk>."""
    print(f"[4/7] проверяю словарь: {path}")
    if not os.path.exists(path):
        die(f"нет файла словаря {path}")
    with open(path, "r", encoding="utf-8") as f:
        lines = [ln for ln in f.read().splitlines() if ln.strip()]

    if len(lines) != expected_classes:
        die(
            f"словарь не подходит голове '{head}': {len(lines)} строк, "
            f"а выход модели имеет {expected_classes} классов",
        )

    tokens: list[str] = []
    idx: list[int] = []
    for ln in lines:
        parts = ln.rsplit(" ", 1)
        if len(parts) != 2 or not parts[1].lstrip("-").isdigit():
            die(f"строка словаря в неверном формате: {ln!r}")
        tokens.append(parts[0])
        idx.append(int(parts[1]))

    if idx != list(range(expected_classes)):
        die(f"индексы словаря не 0..{expected_classes - 1} без пропусков")

    if len(set(idx)) != len(idx):
        die("в словаре есть повторяющиеся индексы")

    if len(set(tokens)) != len(tokens):
        dup = [t for t in tokens if tokens.count(t) > 1]
        die(f"в словаре есть повторяющиеся токены: {sorted(set(dup))[:5]}")

    blank_positions = [i for i, t in enumerate(tokens) if t == BLANK_TOKEN]
    if blank_positions != [expected_classes - 1]:
        die(
            f"токен {BLANK_TOKEN} должен быть ровно на последнем индексе "
            f"{expected_classes - 1}, а он в {blank_positions}",
        )

    print(f"      строк: {len(lines)}, индексы 0..{expected_classes - 1} без пропусков")
    print(f"      дублей токенов нет, {BLANK_TOKEN} на индексе {expected_classes - 1}")
    return tokens


def verify_prepared(model: onnx.ModelProto, head: str, vocab_lines: int) -> int:
    """Сверка уже подготовленного файла с запрошенной головой. Возвращает число классов."""
    meta = {p.key: p.value for p in model.metadata_props}
    outputs = {o.name: shape_dims(o) for o in model.graph.output}

    print(f"      модель уже подготовлена, сверяю с головой '{head}'")

    if list(outputs.keys()) != ["log_probs"]:
        die(f"ожидался единственный выход log_probs, получено {list(outputs.keys())}")

    dims = outputs["log_probs"]
    classes = int(dims[-1]) if str(dims[-1]).isdigit() else -1
    if classes <= 0:
        die(f"не удалось определить число классов у выхода: {dims}")

    expected = HEADS[head]["classes"]
    if classes != expected:
        die(
            f"файл подготовлен для другой головы: выход имеет {classes} классов, "
            f"а для '{head}' нужно {expected}. Возьмите исходную модель и "
            f"пересоберите с --head {head}",
        )

    vocab_size = meta.get("vocab_size", "")
    if not vocab_size.isdigit() or int(vocab_size) != classes:
        die(
            f"vocab_size в метаданных ({vocab_size!r}) не совпадает "
            f"с числом классов выхода ({classes})",
        )

    if int(vocab_size) != vocab_lines:
        die(
            f"переданный словарь ({vocab_lines} строк) не совпадает "
            f"с vocab_size модели ({vocab_size})",
        )

    missing = [k for k in REQUIRED_KEYS if k not in meta]
    if missing:
        die(f"не хватает обязательных метаданных: {missing}")

    if meta.get("is_giga_am") != "1":
        die("метаданные is_giga_am не равны 1")

    print(
        f"      сверка пройдена: classes={classes}, vocab_size={vocab_size}, "
        f"{BLANK_TOKEN} на индексе {classes - 1}",
    )
    return classes


def atomic_save(model: onnx.ModelProto, out: str) -> None:
    """Сохранить во временный файл, проверить и атомарно перенести."""
    out_dir = os.path.dirname(os.path.abspath(out)) or "."
    os.makedirs(out_dir, exist_ok=True)
    fd, tmp = tempfile.mkstemp(suffix=".onnx.tmp", dir=out_dir)
    os.close(fd)
    try:
        onnx.save(model, tmp)
        print(f"      сохранил во временный файл: {os.path.basename(tmp)}")
        reloaded = onnx.load(tmp, load_external_data=False)
        onnx.checker.check_model(reloaded, full_check=False)
        print("      onnx.checker по временному файлу: OK")
        os.replace(tmp, out)          # атомарный перенос
        print("      перенёс на итоговое место")
    finally:
        if os.path.exists(tmp):
            os.remove(tmp)


def sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(4 * 1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def prepare(src: str, tokens_path: str, head: str, out: str, language: str = "Russian") -> dict:
    # Защита источника — первым делом.
    if os.path.abspath(out) == os.path.abspath(src):
        die("нельзя перезаписывать исходный файл — укажите другой --out")
    if not os.path.exists(src):
        die(f"нет файла {src}")
    if head not in HEADS:
        die(f"неизвестная голова {head}, ожидалось {list(HEADS)}")

    expected_classes = HEADS[head]["classes"]

    print(f"[1/7] читаю исходную модель: {src}")
    model = onnx.load(src, load_external_data=False)
    before = describe(model)
    print(f"      узлов: {before['nodes']}, opset: {before['opset']}")

    # ---- [2/7] структура исходника ----
    print("[2/7] проверяю структуру исходной модели")
    feats = before["inputs"].get("features")
    if feats is None:
        die("нет входа 'features'")
    if len(feats) != 3 or str(feats[1]) != str(EXPECTED_FEATURE_DIM):
        die(f"вход 'features' должен быть [batch, {EXPECTED_FEATURE_DIM}, seq], получено {feats}")
    check_graph_integrity(model)
    print(f"      вход features: {feats}")

    already = (
        len(before["outputs"]) == 1
        and "log_probs" in before["outputs"]
        and before["metadata"].get("is_giga_am") == "1"
    )

    # ---- [3/7] словарь (проверяем всегда) ----
    vocab = load_vocab(tokens_path, expected_classes, head)

    # ---- идемпотентность ----
    if already:
        classes = verify_prepared(model, head, len(vocab))
        print(f"[5/7] преобразование не требуется")
        print(f"[6/7] метаданные уже на месте")
        print(f"[7/7] копирую файл без изменений")
        d = os.path.dirname(os.path.abspath(out)) or "."
        os.makedirs(d, exist_ok=True)
        shutil.copyfile(src, out)
        print(f"\nГОТОВО (без изменений): {out}")
        print(f"SHA-256: {sha256(out)}")
        return {"before": before, "after": before, "num_classes": classes, "changed": False}

    # ---- [3/7] выбор головы ----
    print(f"[3/7] выбираю голову: {head} (ожидается {expected_classes} классов)")
    out_name = HEADS[head]["output"]
    wanted = [o for o in model.graph.output if o.name == out_name]
    if len(wanted) != 1:
        die(f"выход {out_name} не найден: {list(before['outputs'].keys())}")
    target = wanted[0]
    num_classes = int(target.type.tensor_type.shape.dim[-1].dim_value)
    if num_classes != expected_classes:
        die(
            f"выход {out_name} имеет {num_classes} классов, "
            f"а для головы '{head}' ожидалось {expected_classes}",
        )
    print(f"      {out_name}: {num_classes} классов — совпадает")

    # ---- [5/7] правка выходов ----
    print("[5/7] оставляю один выход и переименовываю узел-производитель")
    keep_name = target.name
    for o in list(model.graph.output):
        if o.name != keep_name:
            model.graph.output.remove(o)
            print(f"      убран выход: {o.name}")
    node = producer_of(model, keep_name)
    if node is None:
        die(f"не найден узел, производящий {keep_name}")
    for i, name in enumerate(node.output):
        if name == keep_name:
            node.output[i] = "log_probs"
    target.name = "log_probs"
    print(f"      узел {node.op_type}({node.name}): {keep_name} -> log_probs")
    print("      узлы не удалены: энкодер общий для обеих голов")

    # ---- [6/7] метаданные ----
    print("[6/7] добавляю metadata_props")
    meta = {
        "model_type": "EncDecCTCModel",  # из официального экспорта sherpa для v3
        "version": "1",
        "subsampling_factor": "4",       # config.json модели
        "normalize_type": "",
        "vocab_size": str(num_classes),  # сверено со словарём и выходом
        "is_giga_am": "1",               # признак GigaAM для sherpa
        "model_author": "https://github.com/salute-developers/GigaAM",
        "license": "https://github.com/salute-developers/GigaAM/blob/main/LICENSE",
        "language": language,
        "comment": f"GigaAM v4 {head} head for sherpa-onnx",
    }
    while len(model.metadata_props):
        model.metadata_props.pop()
    for k, v in meta.items():
        p = model.metadata_props.add()
        p.key = k
        p.value = str(v)
        print(f"      {k} = {v!r}")

    # ---- [7/7] проверка и атомарное сохранение ----
    print("[7/7] проверяю и сохраняю")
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
    print(f"      итоговый выход: {out_dims}")

    atomic_save(model, out)
    size_mb = os.path.getsize(out) / 1048576
    print(f"\nГОТОВО: {out} ({size_mb:.1f} МБ)")
    print(f"SHA-256: {sha256(out)}")
    return {"before": before, "after": after, "num_classes": num_classes, "changed": True}


def main() -> None:
    ap = argparse.ArgumentParser(description="Подготовка GigaAM v4 для sherpa-onnx")
    ap.add_argument("--src", required=True, help="исходный .onnx (не изменяется)")
    ap.add_argument("--tokens", required=True, help="словарь от той же головы")
    ap.add_argument("--head", default="e2e", choices=sorted(HEADS),
                    help="e2e — с пунктуацией (146), raw — без (61)")
    ap.add_argument("--out", required=True, help="куда сохранить подготовленную копию")
    ap.add_argument("--language", default="Russian")
    args = ap.parse_args()
    prepare(args.src, args.tokens, args.head, args.out, args.language)


if __name__ == "__main__":
    main()


# ==========================================================================
# ПОРТАТИВНОСТЬ: можно ли готовить модель на Android?
# ==========================================================================
# Скрипт использует onnx (Python) — на Android её нет, и она тяжёлая (~50 МБ
# с protobuf). Ставить её в приложение ради правки метаданных нецелесообразно.
#
# На телефоне требуется:
#   1. Добавить 10 полей metadata_props (не переименование — вставка в структуру,
#      побайтово так не сделать).
#   2. Переименовать один строковый выход у одного узла LogSoftmax.
#
# Варианты:
#   а) Готовый файл — подготовить здесь и раздавать как есть (235 МБ).
#      На телефоне только проверка SHA-256 и загрузка через sherpa. Проще и безопаснее.
#   б) Патчер на Kotlin + protobuf-lite (~1.5 МБ) — разобрать ModelProto,
#      заменить метаданные и имя выхода, собрать обратно, сверить SHA-256.
#   в) Побайтовая правка — годится только для переименования строки той же длины;
#      добавить metadata_props так нельзя.
#
# Рекомендация: вариант (а).
