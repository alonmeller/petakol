# פתקול (Petakol)

אפליקציית אנדרואיד: מקליטים הודעה קולית (גם שעות, גם עם מסך כבוי) → הטלפון עצמו מתמלל ומסכם אותה לפתק עם נושא, קטגוריה ונקודות עיקריות.

**הכול מקומי:** ההקלטה, התמלול והסיכום רצים על הטלפון. האינטרנט משמש רק פעם אחת להורדת המודלים.

- הקלטה: שירות חזית (foreground service) עם wake lock, PCM 16kHz — ממשיך עם מסך כבוי עד שעוצרים או עד שנגמר המקום.
- תמלול: [whisper.cpp](https://github.com/ggml-org/whisper.cpp) עם מודל העברית של [ivrit.ai](https://huggingface.co/ivrit-ai) (large-v3-turbo).
- סיכום: [llama.cpp](https://github.com/ggml-org/llama.cpp) עם Gemma 3 4B (Q4_K_M).
- עיבוד ארוך ממשיך מהנקודה שבה נעצר.

## בנייה
כל push ל-main בונה APK דרך GitHub Actions ומפרסם אותו ב-Releases.
