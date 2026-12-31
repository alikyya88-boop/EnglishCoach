# Haftalık bakım notları

**Önce bunu oku:** `docs/UYGULAMA_DENETIM_KURALLARI.md`

**İMZA (31.12.2026, v1.14, build-21):** APK, GitHub gizli ayarlarındaki yeni anahtarla (`SIGN_KS_B64` + `SIGN_KS_PASS`) anahtar devri yapılarak imzalanıyor. build.yml'deki imza adımını ve `app/englishcoach.jks` dosyasını DEĞİŞTİRME; yoksa telefonda güncelleme bozulur. Yeni anahtar SHA-256: 58247686d363… Dosyaların yedeği kullanıcıda.

Her pazar otomatik tarama. Önceden sunulan fikirler tekrar sunulmaz; uygulananlar "✅ yapıldı" diye işaretlenir.

---


## 31.12.2026 — v1.15 (versionCode 16), hafta içi düzeltme

Kullanıcı: "Shadowing'de cümleyi tek seferde ve çok hızlı okumak zorunda kalıyorum, yoksa kesiliyor." Hata tekrarlandı: cümlenin yarısı söylenip durulunca kayıt bitiyor, puan %45 çıkıyordu. Sebep: kısa kayıtlarda ilk sonuç gelince kaydı bitiren `recSingle` (v1.3'ten beri).

### Düzeltme (kullanıcı kartla onayladı; kartta 1.14 yazıyordu, o numara imza sürümünde kullanıldığı için 1.15 oldu)
- Cümle tekrarında (Shadowing ve "Doğrusunu sesli söyle") duraklama kaydı bitirmez, parçalar birleşir. Kayıt; cümlenin sonu duyulunca (son kelime + kelimelerin en az %70'i), 4 sn yeni kelime gelmeyince, 20 sn hiçbir şey duyulmayınca ya da ⏹ ile biter.
- Test: `SentenceRecordingTest` (7 durum) repoya eklendi; "Test" iş akışı her PR'da çalışır. Test için `android.useAndroidX=true` yapıldı, uygulamanın kendisine kütüphane eklenmedi.
- Bilinen sınır: duraklamadan sonra tanıma yeniden başlarken çok kısa bir an kelime kaçabilir. Kullanıcıya sor.
- Geri alma: bu PR geri alınır, versionCode artırılarak yeni sürüm çıkarılır (telefon eski numaraya dönmez).

## 31.12.2026 — Sanal telefon testi eklendi
- Çökme yok (6 durum). Ulaşılan ekranlar: ana ekran ve Ayarlar. Konuşma, Okuma, Dinleme ekranları anahtar istediği için DENENMEDİ.
- Büyük yazı, küçük ekran, internetsiz ve döndürme görüntülerinde bakılan ekranlarda kesilen yazı görülmedi.

## 29.12.2026 — v1.13 (versionCode 14), hafta içi düzeltme

Kullanıcı: "Konuşma bölümünde hep aynı cümle, kalıp ve paragraflar var." Sebep: Shadowing isteği her gün birebir aynıydı, geçmiş hatırlanmıyordu, aynı gün tekrar girince set baştan başlıyordu; sohbette seviye başına 6 konu vardı.

### Değişiklikler (kullanıcı kartla onayladı) — ayrıntılar `Variety.java`
1. **Shadowing:** Her set 42 durumdan biriyle ve sırayla üç türden biriyle gelir (ayrı cümleler / kısa hikâye / karşılıklı konuşma). Son 60 cümle isteğe "tekrarlama" diye eklenir, son 300 cümleye çok benzeyenler telefonda elenir.
2. **Kaldığın yerden devam:** Aynı gün çıkıp girince Shadowing aynı cümleden sürer.
3. **Sohbet:** Seviye başına 25 konu, hepsi bitmeden konu tekrarı yok; 6 farklı açılış; koç son 30 sorusunu tekrar sormaz.
4. **Takıldım:** Önceki önerilerin başlangıçları tekrar edilmez.

Gelecek hafta sor: tekrar hissi azaldı mı?

### Kullanıcı kararı (27.12.2026)
- A–I fikirleri sonra değerlendirilecek; kullanıcı seçmeden hiçbiri yapılmayacak.

---

## 27.12.2026 — v1.12 (versionCode 13)

### Kontrol
- Son 7 günün derlemeleri (build-16 … build-18) başarılı, açık PR yok, repoda yabancı dosya yok.
- Gemini: `gemini-3.5-flash-lite` için kapatma tarihi bulunmadı (Google sayfalarının eldeki kopyası Kasım başından). `gemini-3.1-flash-lite` 7 Mayıs 2027'de kapanacak; sadece yedek modelimiz, liste kendiliğinden güncellenir.
- Android ses tanıma/seslendirmede uygulamayı ilgilendiren yeni bir sorun bulunmadı.

### Bulunan sorunlar ve düzeltmeler
Hata 1–6, telefon taklidi testinde 1.11'de tekrarlandı ve 1.12'de geçti (7. ve 8. maddeler sadece kod incelemesi + derleme).
1. **Çökme (1.11 ile geldi):** Metin hazırlanırken Okuma/Dinleme'den çıkılırsa uygulama kapanabiliyordu.
2. **Shadowing seviyesi:** Biten setin ekranına her dönüşte seviye yeniden artıyordu (testte 1'den 5'e çıktı).
3. **Sohbet kilitlenmesi:** Koç düşünürken Shadowing sekmesine geçip dönünce düğmeler kapalı kalıyordu; gelen cevap kayboluyordu.
4. **Boş/başarısız koç cevabı:** "Tekrar dene" düğmesi çıkmıyor ya da kayboluyordu.
5. **Takıldım:** Öneri geç gelirse kaydı kesiyor ve eski soruya ait öneri gösteriyordu.
6. **Doğruluk yüzdesi:** don’t / don't ve well-known / well known farkı yanlış sayılıyordu.
7. **Ekran kapanması:** Dinleme ve konuşma sırasında ekran kendiliğinden kapanıp sesi durdurabiliyordu. Ses/kayıt sürerken ve son dokunuştan sonraki 3 dakikada açık kalıyor.
8. **Kayıt karışması:** Kayıt sürerken başka bir 🎤 düğmesine basınca iki kayıt birbirine karışıyordu. Değerlendirme bitmeden yeni sohbet de başlatılamıyor.

### Bekleyen fikirler
- A–E (20.12) karar bekliyor; 27.12'de hatırlatıldı.

### Sunulan yeni fikirler
- F. **Okuduğunu/dinlediğini anlat:** Metin bitince koç "bana anlat" der, 1 dakika sesli özetlenir, koç o konuda sohbeti sürdürür. (orta)
- G. **Aynı konuyu üç kez anlat:** 60 → 45 → 30 saniye; akıcılık çalışması. (orta)
- H. **Gerçek hayat sahneleri:** Sohbette konu yerine rol: doktor, otel, iş görüşmesi, tanışma. (kolay)
- I. **Kısa gün:** Yoğun günde 5 dakikalık konuşma seriyi korur; haftada en fazla 2 kez. (kolay)

---

## 25.12.2026 — v1.11 (versionCode 12), hafta içi düzeltme

Kullanıcı Dinleme'de "Bugünkü ücretsiz yapay zekâ kotası doldu" uyarısı aldı; birkaç dakika sonra kendiliğinden düzeldi. Yani dolan büyük olasılıkla dakikalık sınırdı, günlük kota değil. Model ayarı gemini-3.5-flash-lite idi.

### Düzeltmeler (kullanıcı kartla onayladı)
1. **Dakikalık ve günlük sınır ayrıldı:** Dakikalık sınırda uygulama önce başka model dener, olmazsa 5–60 sn bekleyip kendisi tekrar dener. Günlük kotası biten model sıfırlanana kadar tekrar denenmez; uyarıda sıfırlanma saati yazar.
2. **Yedek model sırası:** Önce ücretsiz sınırı geniş "lite" modeller (ölçümlere göre günde ~500), sonra diğer flash modeller (~20).
3. **Yedek metin:** Okuma ve Dinleme için birer hiç açılmamış metin telefonda saklanır; yeni metin alınamazsa o açılır.
4. **Süre:** Okuma/Dinleme'de metin yüklenirken ya da hata ekranında süre artık işlemiyor.

---

## 20.12.2026 — v1.10 (versionCode 11)

### Kontrol
- Son 7 günün tüm "Build APK" derlemeleri başarılı (build-4 … build-15). Repoda yanlışlıkla yüklenmiş dosya yok (16.12'deki .apk zaten silinmişti).
- Gemini: `gemini-3.5-flash-lite` hâlâ destekleniyor, kapatma tarihi yok. 1 Aralık'ta `gemini-2.5-flash` → 3.5 Flash-Lite'a yönlendirildi (bizi etkilemiyor).
- Android SpeechRecognizer/TTS tarafında yeni bilinen bir sorun bulunmadı.

### Bulunan sorunlar ve düzeltmeler
1. **Shadowing donma/çökme riski:** Gemini boş ya da farklı biçimde cümle listesi döndürürse ekran kendini sonsuz kez yeniden çiziyordu (çökme). → Artık "Cümleler alınamadı + Tekrar dene" çıkıyor.
2. **Günlük kota dolunca uygulama duruyordu:** 429 hatasında boşuna bekleyip vazgeçiyordu. → Artık hemen hesaptaki başka bir ücretsiz flash modele geçiyor; o da doluysa Türkçe "kota doldu" mesajı.
3. **İngilizce/teknik hata mesajları:** İnternet yokken "Unable to resolve host…", yarım cevapta "End of input…" gibi mesajlar çıkıyordu. → Türkçe, anlaşılır mesajlar.
4. **Arka planda ses:** Sohbetten çıkınca koçun cevabı geç gelirse telefon arka planda konuşuyordu. → Ekran açık değilse sesli okumuyor (geri dönünce 🔊 ile dinlenebilir).
5. **Eski "Takıldım" kartı:** Sohbet ilerledikten sonra eski öneri kartındaki "🎤 Bunu söyle" yanlış soruya cevap gönderebiliyordu. → Eski öneriler sohbete gönderilmiyor (sadece puan gösteriliyor).
6. **Çağrı merkezi kalıntıları:** Ayarlarda "Müşteri aksanı", "Her çağrıda karışık", defterde "Bir çağrı bitirince…" yazıları ve hiçbir işe yaramayan "Müşterinin yazısını gizle" kutusu. → Yazılar düzeltildi, işe yaramayan kutu kaldırıldı.

### Sunulan fikirler
- A. **Takıldım'ı adım adım azaltma:** 1. aşama tam cevap → 2. aşama sadece cümle başlangıcı + 3 anahtar kelime → 3. aşama sadece anahtar kelimeler. Takıldım kullanımı azaldıkça kendiliğinden geçer. (orta)
- B. **Kalıp defterine aralıklı tekrar + sesli kullanım:** Konuşmaya başlamadan 3 dk: defterden vadesi gelen 5 kalıp; her birini kendi cümlende sesli kullan, koç tek cümleyle onaylar/düzeltir. Bildiğin kalıplar daha seyrek gelir. (orta)
- C. **Günün 60 saniyesi:** Her gün tek bir hazırlıksız konuşma: bir soru, 60 sn kesintisiz anlat; uzunluk, hız ve "ıı" sayısı kaydedilir, haftalık kıyaslanır. (orta)
- D. **Haftalık ilerleme kartı:** Ana ekranda bu hafta / geçen hafta: konuşma hızı, ortalama cevap uzunluğu, Takıldım sayısı. İlerlemeyi gözle görmek motivasyon verir. (kolay)
- E. **Verileri yedekle / geri yükle:** Seviye, seri ve kalıp defteri tek dosyaya aktarılsın; telefon değişince ya da uygulama silinince kaybolmasın. (kolay)

### Kullanıcı kararı (20.12.2026)
- A–E fikirleri bu hafta UYGULANMAYACAK. Kullanıcı v1.10'u hafta içi olduğu gibi kullanacak, 27.12'de karar verecek.
- Gelecek hafta: A–E'yi yeni fikir diye tekrar sunma; "bekleyen fikirler" olarak kısaca hatırlat ve hafta içi kullanım deneyimini sor (ne zorladı, ne işe yaradı).
