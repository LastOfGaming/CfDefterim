CF DEFTERİ - Fabric 1.21.6 (sadece istemci)

Sohbette gelen coinflip sonuç mesajlarını okur ("kazandın", "kaybettin" gibi), miktarı çıkarır,
kâr/zarar, seri ve kazanma yüzdesini tutar. Sunucuya hiçbir şey göndermez.

KOMUTLAR (sadece sende çalışır)
  /cf                 durum ve istatistik
  /cf limit <miktar>  oturum zararı bu kadarı geçince uyar (0 = kapalı), örnek: /cf limit 5000000
  /cf seri <adet>     üst üste bu kadar kayıpta uyar (0 = kapalı)
  /cf test <metin>    bir mesajın tanınıp tanınmadığını dener, örnek: /cf test kazandin 10M
  /cf kayit ac|kapa   gelen mesajları config/cfdefter-chat.txt dosyasına yazar (ayar için)
  /cf sifirla, /cf ac, /cf kapa

AYAR
config/cfdefter.txt içindeki win / lose / amount satırları düzenli ifadedir (küçük harf, Türkçe harfsiz).
Sunucunun mesajı farklıysa config/cfdefter-chat.txt dosyasındaki gerçek satırlara göre değiştirilir.
