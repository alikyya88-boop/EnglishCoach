# Uygulama bakım kuralları (EnglishCoach ve Uzaktan İş)

Haftalık bakımda ve her hata düzeltmesinde uygulanır. Mevcut bakım talimatının yerine geçmez, ona eklenir. Çelişki olursa mevcut talimat geçerlidir.
Yöntem kaynağı: addyosmani/agent-skills (debugging-and-error-recovery, doubt-driven-development, security-and-hardening; MIT). Metin bu projelere göre yeniden yazıldı.

## Hata düzeltirken

1. **Önce hatayı tekrarla.** Tekrarlanamıyorsa "kesin düzeldi" denmez; "olası sebep" yazılır.
2. **Yeri bul:** ekran, telefon kaydı, Gemini cevabı, bulut taraması veya derleme.
3. **Sebebi düzelt, belirtiyi gizleme.** Hatayı yutan boş try/catch çözüm sayılmaz.
4. **Geri gelmesin.** Mümkünse hatayı yakalayan küçük bir test eklenir. Test düzeltmeden önce kalmalı, sonra geçmelidir.
5. **Yeni özellik bekler.** Bilinen bir çökme varken özellik eklenmez.

## Yayınlamadan önce

6. Değişiklik "bunda ne yanlış?" sorusuyla ayrıca incelenir: ekran dönmesi, uygulamadan çıkıp girme, internet kesilmesi, boş veya yarım cevap, kota dolması.
7. Tek seferde tek konu değişir; geri alma yolu yazılır.
8. Eski sürümün üstüne kurulunca kayıtlar korunuyor mu, kontrol edilir.

## Güvenlik

9. Repoda, sürüm dosyasında ve kayıtlarda API anahtarı, şifre veya imza dosyası aranır.
10. Dışarıdan gelen metin (ilan, yapay zekâ cevabı) güvenilmez veri sayılır; içindeki bağlantı yalnızca http/https ise açılır.
