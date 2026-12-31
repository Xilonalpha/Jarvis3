# JARVIS3 — Remedieri cumulative ale mandatului A–Z
31 decembrie 2026 — XilonDev
Bază: arhiva furnizată xilonalpha-xilon-jarvis (3).zip.
SHA-256 bază: e2e9deebba819a421de82e31c932c6dc403fc59730e51769da317c141d78191a.
Remedieri încărcate pe ramura performance-integration, PR #1; main și semnarea de referință păstrate. Fără publicare și fără modificare de binare. APK-ul din arhiva de intrare NU reprezintă sursa modificată. Arhiva cumulativă păstrează intrările nemodificate; patch-ul conține numai fișierele vizate.

## Implementare
- NativeInferenceGate: admitere FIFO în interiorul priorităților, max. 4 cereri în așteptare per NativeModel, expirare așteptare, ID unic; anularea nu eliberează owner-ul activ. Toate generate/generateVision/warmUp/load/projector folosesc aceeași poartă per instanță. Watchdog independent de UI; timpul de admitere intră în buget; modelul nu este eliberat cât timp JNI îl folosește.
- Controller: ID exact pentru chat, vision și rescue; listener per sesiune, coalescing UI, watchdog cu RECOVERING, telemetrie pe ID, finalizare protejată față de callback-uri vechi, barge-in așteaptă ACK pentru traseele urmărite.
- C++: sincronizarea start/abort, warm-up cu ID, invalidarea KV la warm-up eșuat și după vision, bugetul text limitat chiar după context vision mai mare.
- Routing: abținere implicită pentru salut, conversație, întrebări, negație; rescue numai pe mărci imperative; allowlist restrâns, exact o linie; GGUF propune și utilizatorul confirmă. Comenzile directe nu au fost rescrise. Acțiunile rescue din standby nu pleacă automat.
- RAG: identificatori unici ai importurilor, indexare conversațională facultativă într-o coadă limitată separată, metadată AI neverificat, vectorizare înaintea tranzacției, lifecycle ONNX serializat. Coada de indexare NU este durabilă.
- Mesaje: confirmare explicită, destinatar afișat cu canal/adresă/număr, acceptare doar prin expresii afirmative exacte, refuzul egalităților ambigue. Apelurile inițiate prin dialog cer și ele confirmare. Confirmarea generală expiră la 60 s.
- Copilot: generații de execuție, timeout la confirmare, anulare verificată, acțiuni propuse de model cer confirmare, coordonate nesigure blocate, țintă revalidată, DONE etichetat neverificat. Indexul Accessibility verifică windowId, TTL, refresh, vizibilitate și tip de câmp. Nu este o certificare de securitate.
- Automatizări: cooldown și zi memorate, politică explicită de minut ratat (nu rulează retroactiv), prag validat, macro-uri fără ștergere fuzzy, sarcini fără eliminare implicită, lockscreen pe clock monotonic și oprire curăță coada. Graphify folosește decay în funcție de timp și scală euristică explicită.
- Import/descărcări: UUID, decodare imagine subsampled, limită totală audio PCM, validare canal/sample rate, PDF indică numărul real de pagini procesate, GGUF manual până la 12 GiB cu validare magic și fișier temporar separat. Descărcarea nu înlocuiește vechiul GGUF înainte de validare; verifică dimensiunea, limită și termen; arhivele TAR flat au limită expandată și refuză intrări duplicate, instalare director cu backup/rollback. Resume fără ETag a fost dezactivat intenționat.
- Bridge LAN: verificare termen între citiri, nu timeout total strict pentru toate fazele conexiunii.

## Teste efectiv executate
1. Java 21 (compiler disponibil prin com.sun.tools.javac.Main): bash tools/test-native-gate.sh PASSED — coadă, prioritate, expirare, anulare exactă pre-start, owner păstrat până la release, stop-all și 100 cicluri cancel/restart. Acestea sunt cicluri ale porții JVM, NU cicluri JNI/Android.
2. Kotlin 2.0.21: compilate NativeModel, InferenceCoordinator, LocalCalculator, LocalRiskGuard și InferenceCoreSelfTest. PASSED: expirare, watchdog, RECOVERING/ACK, completare stale, calculator și TTL confirmare. JNI nu a fost încărcat/testat în probă.
3. Kotlin 2.0.21 + Android SDK 36 ca classpath: compilate rutarea și dependențele selectate (LocalSovereignBrain, CommandChainSplitter, JarvisSettings, AiVoiceRepository, SensorFusionEngine, LocalTasksVault, VoiceMacroStore, LocalTriggerEngine, LockscreenActionQueue); declarațiile nemodificate MusicSource și NewsCategory extrase din sursă pentru harness fără restul dependențelor Android. PASSED: 6 abțineri, 3 intrări rescue, 3 răspunsuri permise, 2 refuzuri nesigure/multilinie.
4. Python unittest: 15/15 PASSED. Nu validează APK.
5. Adăugate teste JVM Android TaskRuntimeTest și pas CI Core pentru poarta Java. Nu au fost rulate testele Android/JNI integrale.

## Reconciliere A–Z (starea reală, nu procent estimat)
A: sursa exactă identificată; inventar modificări inclus. Reproducerea fizică și inventarul istoric complet rămân deschise.
B: telemetrie ID îmbunătățită. Benchmark 30x, p50/p95, memorie, temperatură, Perfetto neexecutate.
C: aplicat routing și limitare rescue; regresii Android complete rămân.
D: poartă comună per engine și controller îmbunătățit; de validat toate combinațiile lifecycle și eventualele instanțe multiple.
E: anulare/watchdog și ACK, recuperare chat. Nu poate forța terminarea unui JNI blocat; izolarea de proces și 100 cicluri JNI rămân de decis/testat.
F: corecții KV/warm-up/vision; teste cache fresh și prompt trunchiat pe modele reale rămân.
G: fără tuning agresiv; benchmark SoC și profiluri rămân.
H: coalescing și izolarea progresului; protocol delta complet, stop/think/TTS și timpi măsurați rămân.
I: protecție UI la callback vechi; startup lazy, Baseline Profiles, macrobenchmark și R8 rămân.
J: vectorizare în afara tranzacției, indexare separată, ONNX lifecycle și import unique. Identitate hash embedder, migrare și indexare durabilă rămân.
K/L: oprire și barge-in pentru traseele urmărite; STT Offline nu mai revine automat la serviciul de rețea. Modele fizice STT/TTS, Bluetooth, wake, ownership AudioRecord și deadline-uri necesită probe.
M: păstrate remediile AI Studio; cameră/PPG/animații nevalidate fizic.
N: calculator confirmat prin teste; rutarea suplimentară întărită. Regresia integrală a comenzilor și STT rămâne.
O: RemoteInput necesită confirmarea ciornei exacte, expirare la 30 s, invalidare la modificarea notificării, consum unic și verificarea aplicației sursă. Eliminat click Send automat la compunerea mesajelor; utilizatorul trimite manual. Testele pe dispozitiv și validarea livrării rămân obligatorii.
P: Copilot siguranță întărită. Verificarea obiectivelor și suitele injection/UI complete rămân.
Q: cooldown, macro, tasks, lockscreen, Graphify remediate static; lanțurile se opresc la confirmări și cereri LAN/asincrone urmărite. Testele Android pe date mock și atomicitate între instanțe rămân.
R: limite importuri, UUID și PCM; timeout OCR cu lifecycle, resampling incremental și testele fișierelor corupte rămân.
S: verificare GGUF și download/rollback; ETag/Content-Range real, checksum și atomicitate perechi VLM/ONNX rămân.
T: bridge termen citire, PC mutație doar cu confirmare, autentificare intent wake prin token RAM unic; extras inline ignorate. Widget fără afirmație 100% offline, tile reflectă serviciul wake. Pinning, stocare credențiale, limită totală conexiune și cleartext global rămân.
U: fără modificări vendor; inventar licențe integral rămâne.
V: mecanisme locale aplicate (admitere, coalescing, indexare separată); benchmark necesar.
W: teste Java/Kotlin/Python; CI Android/Core/Sherpa trecut pe a041ed1; commiturile ulterioare necesită reverificare.
X: criterii fizice nevalidate. Nu este dovedită reducerea TTFT p95 sau eliminarea ANR.
Y/Z: sursa cumulativă și raport în PR #1. APK de test disponibil ca artefact al build-ului verde a041ed1; nu include corecțiile ulterioare. Semnătura efectivă și testul fizic rămân de verificat.

## Cum se aplică
Patch-ul: extrage peste rădăcina copiei exacte a sursei primite. Nu șterge datele utilizatorului sau alte repo-uri. Arhiva cumulativă: folosește direct ca bază a unui repo de lucru, dar exclude cache-urile generate (.gradle, app/.cxx, app/build) de la commit/build curat. Nu instala APK-ul vechi din arhivă: nu conține modificările de aici. Rulează CI Android/Core/Sherpa pe ramura autorizată, apoi instalează APK-ul actualizat numai cu semnătură compatibilă.
Test fizic: comandă YouTube, salut, întrebare GGUF, 30 rulari cold/warm același model, anulare înainte de start/prefill/decode/vision, confirmări mock, mod avion; colectează logcat XilonPerf și TTFT fără conținut privat. Dacă nativul refuză ACK, nu porni altă inferență pe același handle.

## Benchmark pe dispozitiv — fără rezultate fabricate
Într-un terminal cu adb configurat, pornește capturarea filtrată înainte de fiecare scenariu (nu salvează prompturile):
```bash
adb logcat -T 1 -v brief XilonPerf:I '*:S' | python3 tools/benchmark-gguf.py --scenario warm-text-rag-off --expected 30 --output results/warm-text-rag-off
```
Efectuează 30 cereri identice ca tip și condiții, apoi oprește fluxul logcat din alt terminal sau rulează captura logcat într-un fișier local filtrat și folosește redirecționare stdin către parser. Înregistrează separat modelul, quantizarea, RAM, temperatură, versiunea Android, configurația și commitul. Repetă pentru cold/warm, voice/text, RAG on/off și baseline pe același dispozitiv. Parserul exportă CSV/JSON doar cu câmpurile numerice și stările permise, exclude cererile fără măsurători din percentile și raportează separat erorile/anulările/măsurătorile lipsă. Proba sintetică a parserului a trecut 5 verificări; nu este benchmark real. Nu combina scenarii sau reporniri de proces într-o singură serie. 
