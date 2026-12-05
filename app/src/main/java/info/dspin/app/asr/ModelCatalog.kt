package info.dspin.app.asr

/**
 * Каталог офлайн-моделей распознавания речи.
 *
 * GigaAM v4 и GigaAM Multilingual v2 (Сбер, MIT, ноябрь 2026) + Zipformer-RU (Apache-2.0).
 * Англоязычные модели (Whisper, Parakeet, Canary) в каталог не попадают.
 *
 * Каждая запись: файл → что нужно сделать при установке (copy / rename / patch-bpe / fix-tokens).
 */
data class ModelFile(
    /** Имя файла в репозитории Hugging Face. */
    val name: String,
    val size: Long,
    val transform: Transform = Transform.NONE,
    /** Под каким именем положить файл на телефон (по умолчанию — как в репозитории). */
    val asName: String? = null,
) {
    enum class Transform {
        /** Скопировать как есть. */
        NONE,
        /** SentencePiece-модель: токены превращаются из `<unk> 0` в `<blk> 0`. */
        PATCH_BPE,
        /** SentencePiece-модель: токены превращаются из `<blk> N` в `<blank> N` (для CTC). */
        FIX_TOKENS,
    }
}

data class ModelSpec(
    /** Имя каталога на телефоне (латиницей). */
    val dir: String,
    val title: String,
    /** Краткое описание для экрана выбора. */
    val description: String,
    /** Размер в MB (примерно). */
    val sizeMb: Long,
    /** Из чего собирается в один токен-файл. */
    val repo: String,
    val files: List<ModelFile>,
    /** Требуется ли для неё punctuation/tokenizer (у GigaAM yes). */
    val kind: Kind,
    val family: Family = Family.GIGAAM,
    val language: String = "Русский",
    /** true — распознавание по сети через DeepSeek (ничего не скачивается). */
    val online: Boolean = false,
) {
    enum class Kind { CTC, TRANSDUCER }

    /** Семейство модели: от него зависит размер признаков (64 у GigaAM, 80 у Zipformer). */
    enum class Family { GIGAAM, ZIPFORMER }

    val totalBytes: Long get() = files.sumOf { it.size }

    fun url(file: String) = "https://huggingface.co/$repo/resolve/main/$file"

    companion object {
        /**
         * GigaAM v4 (Сбер, 27 ноября 2026) — CTC, русский и английский, с пунктуацией.
         * Заменила v3: по заявлению Сбера ошибается реже v3 и Whisper.
         * ONNX-сборка: istupakov/gigaam-v4-onnx (INT8, 236 МБ).
         */
        val GIGAAM_V4 = ModelSpec(
            dir = "gigaam-v4",
            title = "GigaAM v4 (Сбер) · русский",
            description = "Рекомендуется: новее v3, точнее на разговорной речи, с пунктуацией. " +
                "Понимает и английские вставки.",
            sizeMb = 236,
            repo = "istupakov/gigaam-v4-onnx",
            files = listOf(
                ModelFile("v4_ctc.int8.onnx", 247_197_219, ModelFile.Transform.NONE, "model.int8.onnx"),
                ModelFile("v4_ctc_vocab.txt", 333, ModelFile.Transform.NONE, "tokens.txt"),
            ),
            kind = Kind.CTC,
        )

        /**
         * GigaAM Multilingual v2 (Сбер, ноябрь 2026) — 21 язык, CTC.
         * Нужна, когда в записи звучит не только русский.
         */
        val GIGAAM_MULTILINGUAL = ModelSpec(
            dir = "gigaam-multilingual",
            title = "GigaAM Multilingual · 21 язык",
            description = "Русский, английский и языки СНГ/Европы. Пунктуации нет. " +
                "Выбирайте, если в записях бывает иностранная речь.",
            sizeMb = 215,
            repo = "i2z1/gigaam-multilingual-ctc-onnx-int8",
            files = listOf(
                ModelFile("model.int8.onnx", 224_762_512),
                ModelFile("tokens.txt", 391),
            ),
            kind = Kind.CTC,
        )

        /** GigaAM v3 (Сбер) — проверенная рабочая модель, стоит по умолчанию. */
        val GIGAAM_V3 = ModelSpec(
            dir = "gigaam-v3",
            title = "GigaAM v3 (Сбер) · русский",
            description = "Рабочая модель: точнее всего на разговорной русской речи, с пунктуацией.",
            sizeMb = 215,
            repo = "csukuangfj/sherpa-onnx-nemo-ctc-punct-giga-am-v3-russian-2025-12-16",
            files = listOf(
                ModelFile("model.int8.onnx", 224_893_661),
                ModelFile("tokens.txt", 2_007),
            ),
            kind = Kind.CTC,
        )

        /** Zipformer-RU — лёгкая, быстрее и меньше памяти. */
        val ZIPFORMER_RU = ModelSpec(
            dir = "zipformer-ru",
            title = "Zipformer RU · русский, лёгкая",
            description = "В 3 раза меньше по памяти и чуть быстрее, пунктуации нет. Для слабых телефонов.",
            sizeMb = 74,
            repo = "csukuangfj/sherpa-onnx-zipformer-ru-int8-2025-04-20",
            files = listOf(
                ModelFile("decoder.onnx", 2_093_080),
                ModelFile("encoder.int8.onnx", 70_876_638),
                ModelFile("joiner.int8.onnx", 259_417),
                ModelFile("tokens.txt", 6_388, ModelFile.Transform.PATCH_BPE),
            ),
            kind = Kind.TRANSDUCER,
            family = Family.ZIPFORMER,
        )

        /**
         * Распознавание через DeepSeek (по сети, платно). Это не файл модели на телефоне,
         * а запрос к API: в каталоге показывается рядом с офлайн-моделями, чтобы можно было
         * выбрать «чем расшифровывать» в одном месте.
         */
        val DEEPSEEK = ModelSpec(
            dir = "deepseek",
            title = "DeepSeek · распознавание по сети",
            description = "Без скачивания: речь уходит в DeepSeek и возвращается текстом. Нужен ключ и интернет, " +
                "каждая фраза оплачивается. Обычно точнее на шумной записи и с именами.",
            sizeMb = 0,
            repo = "",
            files = emptyList(),
            kind = Kind.CTC,
            online = true,
        )
        /**
         * Полный список для показа: GigaAM v4 (новая, по умолчанию), Multilingual v2,
         * Zipformer (лёгкая) и DeepSeek (по сети).
         * Требует sherpa-onnx 2.x — в 1.13.8 ONNX-граф v4 не читается.
         */
        val ALL: List<ModelSpec> = listOf(GIGAAM_V3, ZIPFORMER_RU, DEEPSEEK)

        /**
         * Модели, которые код знает, но пока не показывает.
         * GigaAM v4 и Multilingual v2 ждут поддержки в sherpa-onnx (issue #4328 открыт):
         * их ONNX-файлы не содержат метаданных, которые sherpa требует при загрузке
         * ('vocab_size' does not exist in the metadata), поэтому приложение падало.
         */
        val HIDDEN: List<ModelSpec> = listOf(GIGAAM_V4, GIGAAM_MULTILINGUAL)

        fun byDir(dir: String?): ModelSpec? = ALL.firstOrNull { it.dir == dir }
    }
}
