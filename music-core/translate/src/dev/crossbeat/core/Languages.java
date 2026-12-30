package dev.crossbeat.core;

import java.lang.Character.UnicodeScript;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The languages that ML Kit translates, and which of them each line of a song is in. ML Kit could tell too, but it
 * would have to start for that, and then it reports to Google. So this goes by the letters. Where several languages
 * share them, it counts everyday words and the letters that only some of them have, in the line and in the whole song.
 */
final class Languages {
    private static final class Known {
        final String code, name;
        final UnicodeScript script;

        Known(String code, String name, UnicodeScript script) {
            this.code = code;
            this.name = name;
            this.script = script;
        }
    }

    /** The likely ones come first: they win when two fit equally well. */
    private static final List<Known> ALL = new ArrayList<>();
    /** One bit for each language that has the word or the letter, by its place in {@link #ALL}. */
    private static final Map<String, Long> WORDS = new HashMap<>();
    private static final Map<Character, Long> LETTERS = new HashMap<>();

    /**
     * @param code    null for one that ML Kit doesn't translate and that would pass for another
     * @param letters what it has besides a to z, or besides the Cyrillic letters that all languages here share. Null
     *                when no other language here has its script.
     * @param words   its most common ones in songs. With l' stands for every word that begins like that.
     */
    private static void add(String code, String name, UnicodeScript script, String letters, String words) {
        long bit = 1L << ALL.size();
        ALL.add(new Known(code, name, script));
        if (letters == null) return;
        for (char c : letters.toCharArray()) LETTERS.merge(c, bit, (a, b) -> a | b);
        for (String w : words.split(" ")) WORDS.merge(w, bit, (a, b) -> a | b);
    }

    static {
        UnicodeScript latin = UnicodeScript.LATIN, cyrillic = UnicodeScript.CYRILLIC, arabic = UnicodeScript.ARABIC;
        add("en", "English", latin, "", "the you i me my we is are was be been am and to of in it that this with for on your don't i'm it's can't you're i'll i've that's won't ain't let's we're there's he's she's isn't didn't we'll you'll i'd couldn't wouldn't doesn't all no not what when where who why how just like know want love so but if never will at have do there here they she he her his him us our from up down out away now go got get let come say see feel make take need time night way one more could would should gonna wanna gotta cause baby a an as by or then than too were has had did some every heart them their");
        add("es", "Spanish", latin, "áéíñóúü", "el la los las un una de del y en que no me te se mi tu su yo tú él ella nosotros es está estoy eres soy son por para con sin más pero si sí como cuando donde qué quién porque lo le les al todo todos nada nunca siempre ya muy hay quiero quiere puedo sé voy va vida amor corazón noche día tiempo hoy aquí ti mí esta este eso esto ser hacer vez he ha a o fue tus mis eso solo");
        add("fr", "French", latin, "àâçéèêëîïôùûüœæ", "je tu il elle on nous vous ils elles le la les un une des de du et est c' j' l' d' n' qu' s' m' t' pas que qui dans pour sur avec mon ma mes ton ta tes son sa ses moi toi me te se ce cette ça au aux en y a ai as es suis sont était être avoir fait plus tout tous rien jamais mais ou où si comme quand sans veux peux sais vie amour coeur cœur nuit jour temps toujours encore dis faire va vais bien même");
        add("de", "German", latin, "äöüß", "der die das den dem des ein eine einen einem einer und ist ich du er sie es wir ihr mich dich mir dir mein meine dein deine sein uns euch nicht kein keine dass daß was wer wo wie wenn aber denn um zu mit für auf in an aus nach bei oder auch noch schon dann da so kann will weiß hab habe hast hat bin bist sind war geh geht machen lass nie immer alles nichts liebe herz nacht tag zeit hier jetzt wieder mehr nur muss wird werden von vom im am zum zur ohne doch mal man");
        add("it", "Italian", latin, "àèéìòóù", "il lo la i gli le un una uno di del della dei delle e è che non mi ti si ci vi me te se mio mia tuo tua suo sua io tu lui lei noi voi sono sei ho hai ha siamo per con senza più ma come quando dove chi perché cosa al alla nel nella sul tutto tutti niente mai sempre già molto c' l' d' dell' voglio vuoi posso so vado va vita amore cuore notte giorno tempo oggi qui questo questa quello essere fare ancora solo anche da a o in era");
        add("pt", "Portuguese", latin, "ãáàâçéêíóôõú", "o a os as um uma de do da dos das e em no na nos nas que não me te se meu minha teu tua seu sua eu você ele ela nós é está estou sou são por para pra com sem mais mas si sim como quando onde quem porque lhe ao à tudo todo nada nunca sempre já muito há quero quer posso sei vou vai vida amor coração noite dia tempo hoje aqui mim ti isso esse essa este esta foi ser fazer vez só também até era tá pelo pela");
        add("id", "Indonesian", latin, "", "aku kau kamu dia kita kami mereka ku mu yang dan di ke dari ini itu tidak tak bukan ada adalah untuk dengan tanpa pada akan telah sudah masih bisa dapat mau ingin harus jangan hanya tapi tetapi karena jika kalau seperti apa siapa mana kapan mengapa kenapa bagaimana sekarang selalu pernah semua cinta hati hatiku malam hari waktu sini lagi lebih sayang rindu saat bila engkau diriku dirimu saya anda gak nggak udah aja dalam juga sangat apakah bahwa punya kalian bilang kota uang cuma");
        add("tr", "Turkish", latin, "çğıöşüâîû", "ve bir bu şu o ben sen biz siz onlar beni seni bana sana benim senin bizim ne kim nerede neden nasıl niye mi mı mu mü değil yok var ama çünkü eğer gibi kadar için ile daha çok her hiç hep şimdi artık yine hala aşk aşkım seviyorum sevgi kalp kalbim gece gün zaman burada gel git olsun oldu olur olan istiyorum biliyorum sensiz bende sende içinde da de ki ya onu diye");
        add("pl", "Polish", latin, "ąćęłńóśźż", "i w na z do się nie to jest że ja ty on ona my wy oni mnie ciebie mi ci mój moja moje twój twoja jak co kto gdzie kiedy dlaczego czy ale bo jeśli gdy tylko już jeszcze zawsze nigdy wszystko nic miłość kocham serce noc dzień czas tu tutaj teraz znów więcej bez dla od po za przez przed pod o u są był była będzie być mam masz ma chcę wiem mogę jestem jesteś tak tego tym a cię ze we");
        add("nl", "Dutch", latin, "ëéïóöüèê", "de het een en van ik je jij hij zij ze we wij jullie mij me mijn jouw zijn haar is ben bent was niet geen dat die dit deze wat wie waar hoe als maar want om te met voor op in aan uit naar bij of ook nog al wel dan er toch zo kan wil weet heb heeft hebt gaan ga gaat doen laat nooit altijd alles niets liefde hart nacht dag tijd hier nu weer meer alleen moet zal zou jou ons hem over");
        add("ro", "Romanian", latin, "ăâîșțşţ", "și şi eu tu el ea noi voi ei un o de la în in pe cu din că ca să sa nu mă te se îți îmi mi ți e este ești sunt am ai are a fi fost pentru fără mai dar dacă cum când unde cine ce care tot toate nimic niciodată mereu vreau vrei pot știu viață viața dragoste iubire iubesc inima inimă noapte noaptea zi timp azi aici mine tine asta acest această meu mea tău ta lui lor doar s sau ne îl le");
        add("sv", "Swedish", latin, "åäöé", "och att det är en ett jag du han hon vi ni de mig dig min mitt mina din ditt sin som inte ingen på i av för med till från om men när var vad vem hur så kan vill vet har hade ska skulle blir bli går gå gör göra låt aldrig alltid allt inget kärlek hjärta natt dag tid här nu igen mer bara måste den detta finns eller också än oss er utan man mot över under vara nån något någon där");
        add("da", "Danish", latin, "æøåé", "og at det er en et jeg du han hun vi i de mig dig min mit mine din dit sin som ikke ingen på af for med til fra om men når var hvad hvem hvor hvordan så kan vil ved har havde skal skulle bliver blive går gå gør gøre lad aldrig altid alt intet kærlighed hjerte nat dag tid her nu igen mere kun må den dette findes eller også end os jer uden man mod over under være været noget nogen hvis der dig");
        add("no", "Norwegian", latin, "æøåéòô", "og at det er en et jeg du han hun vi dere de meg deg min mitt mine din ditt sin som ikke ingen på av for med til fra om men når var hva hvem hvor hvordan så kan vil vet har hadde skal skulle blir bli går gå gjør gjøre la aldri alltid alt ingenting kjærlighet hjerte natt dag tid her nå igjen mer bare må den dette finnes eller også enn oss uten man mot over under være vært noe noen hvis der i eg ikkje");
        add("fi", "Finnish", latin, "äöå", "ja on ei en et se että minä sinä hän me te he mä sä mun sun minun sinun minua sinua minut sinut mulle sulle mua sua oon oot olen olet oli ole olla mutta kun kuin jos niin mitä mikä kuka missä miksi miten vain vaan nyt aina koskaan kaikki mitään rakkaus rakastan sydän yö yön päivä aika täällä taas enää vielä voi voin haluan tiedän tää tämä tuo ne sen sitä kanssa pois ilman tulee hänen");
        add("cs", "Czech", latin, "áčďéěíňóřšťúůýž", "a v na z do se si ne to je že já ty on ona my vy oni mě mne tě tebe mi ti můj moje má tvůj tvoje jak co kdo kde kdy proč ale když jen už ještě vždy nikdy všechno nic láska miluju srdce noc den čas tady tu teď zas víc bez pro od po za přes před pod o u s k jsou byl byla bude být mám máš chci vím můžu jsem jsi jsme tak ten ta toho tím není jako nebo i by");
        add("sk", "Slovak", latin, "áäčďéíĺľňóôŕšťúýž", "a v na z do sa si nie to je že ja ty on ona my vy oni ma mňa ťa teba mi ti môj moje moja tvoj tvoje ako čo kto kde kedy prečo ale keď len už ešte vždy nikdy všetko nič láska milujem ľúbim srdce noc deň čas tu tam teraz zas viac bez pre od po za cez pred pod o u s k sú bol bola bude byť mám máš má chcem viem môžem som sme tak ten tá toho tým alebo i by");
        add("hr", "Croatian", latin, "čćđšž", "i u na s do se si ne to je da ja ti on ona mi vi oni me te mene tebe moj moja tvoj tvoja kako što šta tko ko gdje gde kad kada zašto ali jer ako samo već još uvijek uvek nikad nikada sve ništa ljubav volim srce noć dan vrijeme tu sada opet više bez za od po kroz pred pod o kod su bio bila bit će ću biti imam imaš ima hoću znam mogu sam smo tako taj toga tim nije nisam kao ili nema a iz li bih nego ovo ovdje danas prije");
        add("sl", "Slovenian", latin, "čšž", "in v na z do se si ne to je da jaz ti on ona mi vi oni me te mene tebe moj moja tvoj tvoja kako kaj kdo kje kdaj zakaj ali pa ampak ko če samo že še vedno nikoli vse nič ljubezen ljubim srce noč dan čas tu zdaj spet več brez za od po čez pred pod o pri so bil bila bo biti imam imaš ima hočem vem lahko sem smo tako ta tega tem ni kot s bi nisem kar");
        add("hu", "Hungarian", latin, "áéíóöőúüű", "a az és egy hogy nem van én te ő mi ti ők engem téged nekem neked meg csak ha de mert mint mit ki hol miért hogyan most mindig soha minden semmi szerelem szeretlek szív szívem éj éjszaka nap idő itt újra több még már is volt lesz vagyok vagy lehet tudom akarom kell el fel ne jó olyan ez ezt azt ami aki nélkül után között s sem ha úgy");
        add("tl", "Tagalog", latin, "ñ", "ang ng sa na ay mga at ko mo ka ako ikaw siya kami tayo kayo sila akin iyo kanya natin namin hindi wala may mayroon lang naman din rin pa ba kung kapag dahil para pero ano sino saan kailan bakit paano ngayon lagi palagi kailanman lahat pag ibig pagibig mahal puso gabi araw oras dito muli ito iyan iyon nang si ni kay isang kita sana huwag gusto alam ibig aking iyong nga po mong kong");
        add("vi", "Vietnamese", latin, "àáâãèéêìíòóôõùúýăđĩũơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ", "tôi anh em bạn mình ta chúng là không và của có một những các cho với trong ngoài người này đó đây khi nào đâu ai gì sao như thế nhưng vì nếu thì mà đã đang sẽ còn cũng được rồi lại nữa mãi yêu thương nhớ tình trái tim đêm ngày thời gian bao giờ đi về đến từ hãy chỉ muốn biết ở ra vào trên");
        add("ca", "Catalan", latin, "àçèéíïòóúü", "el la els les un una de del dels i en que no em et es meu meva teu teva seu seva jo tu ell ella nosaltres és està estic ets sóc soc són per amb sense més però si sí com quan on qui perquè li al als tot tots res mai sempre ja molt hi ha vull vol puc sé vaig va vida amor cor nit dia temps avui aquí mi això aquest aquesta l' d' s' m' t' n' ens us fer cop només també fins he has hem");
        add("gl", "Galician", latin, "áéíñóúü", "o a os as un unha de do da dos das e en no na nos nas que non me te se meu miña teu túa seu súa eu ti el ela nós é está estou son por para con sen máis pero si como cando onde quen porque lle ao á todo nada nunca sempre xa moi hai quero quere podo sei vou vai vida amor corazón noite día tempo hoxe aquí min iso ese esa este esta foi ser facer vez só tamén ata che unhas era isto");
        add("sq", "Albanian", latin, "ëç", "dhe të në një për me nga që si nuk s' unë ti ai ajo ne ju ata mua ty më im ime yt jote tij është jam je janë ka kam ke do po jo vetëm por nëse kur ku kush çfarë pse tani gjithmonë kurrë gjithçka asgjë dashuri dashuria zemër zemra natë nata ditë koha këtu përsëri shumë pa dua di mund u e i se ishte edhe mos ta");
        add("lt", "Lithuanian", latin, "ąčęėįšųūž", "ir yra kad aš tu jis ji mes jūs jie mane tave man tau mano tavo savo ne nėra tik bet jei jeigu kaip kas kur kada kodėl kai dabar visada niekada viskas nieko meilė myliu širdis širdy naktis diena laikas čia vėl daugiau be į iš su už ant po prie nuo per apie buvo bus būti esu esi turiu noriu žinau galiu tai šis ta tą jau dar taip ar ką labai");
        add("lv", "Latvian", latin, "āčēģīķļņšūž", "un ir ka es tu viņš viņa mēs jūs viņi mani tevi man tev mans mana tavs tava savu ne nav tikai bet ja kā kas kur kad kāpēc tagad vienmēr nekad viss nekas mīlestība mīlu sirds nakts diena laiks šeit atkal vairāk bez uz no ar par pie līdz pēc bija būs būt esmu esi gribu zinu varu tas tā to jau vēl tik vai ko ļoti");
        add("et", "Estonian", latin, "äõöüšž", "ja on ei see et ma mina sa sina ta me te nad mind sind mu su minu sinu mulle sulle olen oled oli ole olla aga kui siis mis kes kus miks kuidas ainult nüüd alati kunagi kõik midagi armastus armastan süda öö päev aeg siin jälle enam veel võib tahan tean seda selle koos ilma läbi üle ära nii ka või tuleb pole oma");
        add("is", "Icelandic", latin, "áðéíóúýþæö", "og að það er ég þú hann hún við þið þeir mig þig mér þér minn mín mitt þinn þín sinn sem ekki engin á í af fyrir með til frá um en þegar var hvað hver hvar hvernig svo get vil veit hef hefur hafði skal mun verður verða fer fara gera láttu aldrei alltaf allt ekkert ást hjarta nótt dagur tími hér nú aftur meira bara eða líka okkur án yfir undir vera ertu þetta þessi eru ef");
        add("ga", "Irish", latin, "áéíóú", "an na agus is tá mé tú sé sí muid sinn sibh siad mo do a ár bhur nach níl ní ag ar as le i faoi ó go mar ach má dá cad cé cá conas nuair anois gcónaí riamh gach rud grá croí oíche lá am anseo arís níos mó gan bhí beidh bheith agam agat aige aici orm ort liom leat dom duit féin sin seo mise tusa don den sa");
        add("cy", "Welsh", latin, "âêîôûŵŷ", "y yr yn a ac i o mae dw wyt ti fi chi ni nhw hi ef fe fy dy ei ein eich eu ddim nid dim oes ond os fel beth pwy ble pryd pam sut nawr rwan bob amser byth popeth cariad calon nos dydd yma eto mwy heb gyda ar at gan bod bydd roedd oedd yw ydy yw'r i'r a'r o'r rwy'n dwi dw'i eisiau gwybod mi hefyd un am wedi hon hyn");
        add("af", "Afrikaans", latin, "êëéèôûïîáúóí", "die n en van ek jy hy sy ons julle hulle my jou haar is was nie geen dat wat wie waar hoe as maar want om te met vir op in aan uit na by of ook nog al dan daar so kan wil weet het gaan doen laat nooit altyd alles niks liefde hart nag dag tyd hier nou weer meer moet sal sou wees dit hierdie jou myne");
        add("sw", "Swahili", latin, "", "na ya wa ni kwa si mimi wewe yeye sisi nyinyi wao yangu yako yake yetu hii hiyo huu hapa leo sasa kama lakini kwamba nini nani wapi lini daima kamwe kila kitu upendo nakupenda moyo usiku siku wakati tena zaidi bila katika nataka najua naweza ndiyo hapana sana pia au la za cha vya mungu wangu wako mpenzi wake hakuna ndio huyu kuwa hayo ili");
        add("ht", "Haitian Creole", latin, "èòà", "mwen ou li nou yo yon nan pou ak pa se te ki ke sa si men paske kote kijan kisa poukisa lè kounye a toujou janm tout anyen lanmou renmen kè nwit jou tan isit ankò plis san ap pral gen fè di konnen vle kapab m' l' ti moun zanmi la sou ale te yon epi gade");
        add("eo", "Esperanto", latin, "ĉĝĥĵŝŭ", "la kaj de en al ne mi vi li ŝi ĝi ni ili mia via lia ŝia nia estas estis estos esti ke kiu kio kie kiam kial kiel se sed ĉar por kun sen pri per sur sub ĉi tiu tio ĉio nenio ĉiam neniam nun jam ankoraŭ amo amas koro nokto tago tempo tie ree pli nur ankaŭ min vin lin havas volas scias povas unu ĉu da el tre");
        add("mt", "Maltese", latin, "ċġħżàèìòù", "il l li u ta ma hu hi jien int inti aħna intom huma tiegħi tiegħek tagħha dan din dawn għal minn fi f' b' biex meta fejn min x' xi għax jekk bħal kif issa dejjem qatt kollox xejn imħabba inħobbok qalb qalbi lejl jum ħin hawn mill bla fuq taħt kien kienet qed se m' mhux hemm għandi għandek kull wieħed t' ma' tal fil it id is");
        add("ms", "Malay", latin, "", "aku kau kamu awak dia kita kami mereka ku mu yang dan di ke dari ini itu tidak tak bukan ada adalah ialah untuk dengan tanpa pada akan telah sudah masih boleh dapat mahu nak ingin harus jangan hanya sahaja tapi tetapi kerana jika kalau seperti apa siapa mana bila mengapa kenapa bagaimana sekarang selalu pernah semua cinta hati hatiku malam hari waktu sini lagi lebih sayang rindu saat engkau diriku dirimu saya dalam juga sangat adakah bahawa apabila perkara tiada masa esok selepas cuba kawan");
        add("ru", "Russian", cyrillic, "ёъыэщьюяйи", "я ты он она мы вы они меня тебя мне тебе мной мой моя моё мое твой твоя и в на с не это что как кто где когда почему но потому если только уже ещё еще всегда никогда всё все ничего любовь люблю сердце ночь день время здесь снова без для от по за про был была было будет быть есть нет так ли до из у к о а же бы вот нас вас его её мы ну");
        add("uk", "Ukrainian", cyrillic, "ґєіїщьюяйи", "я ти він вона ми ви вони мене тебе мені тобі мій моя моє твій твоя і й в у на з не це що як хто де коли чому але бо якщо тільки вже ще завжди ніколи все нічого любов кохання люблю кохаю серце ніч день час тут знову без для від по за про був була буде бути є немає так чи до та із зі ж би нас вас його її");
        add("bg", "Bulgarian", cyrillic, "ъщьюяйи", "аз ти той тя ние вие те мен теб ме ми моя мой моето твой твоя и в във на с със не това че как какво кой къде кога защо но защото ако само вече още винаги никога всичко нищо любов обичам сърце сърцето нощ нощта ден време тук пак без за от по през беше ще бъде съм си е да се го я ли до");
        add("be", "Belarusian", cyrillic, "ёіўыэьюяй", "я ты ён яна мы вы яны мяне цябе мне табе мой мая маё твой твая і у ў на з не гэта што як хто дзе калі чаму але бо каб толькі ўжо яшчэ заўсёды ніколі усё ўсё нічога каханне кахаю сэрца ноч дзень час тут зноў без для ад па за пра быў была будзе быць ёсць няма так ці да");
        add("mk", "Macedonian", cyrillic, "ѓѕјљњќџи", "јас ти тој таа ние вие тие мене тебе ме те ми мојот моја мое твојот твоја и во на со не ова тоа дека како што кој каде кога зошто но зашто ако само веќе уште секогаш никогаш сè се ништо љубов сакам срце срцето ноќ ноќта ден време тука пак без за од по низ беше ќе биде сум си е да го ја ли до нема има имам имаш знам пред под или а");
        add("ar", "Arabic", arabic, "كيةىأإؤئءآ", "في من على يا أنا انا أنت انت حبيبي حبيبتي ما لا كل هو هي نحن أن ان إن إلى الى عن مع هذا هذه كان لم لن قد أو او بين قلبي قلب الحب حب الليل ليل عيني عينيك روحي بعد قبل كيف ليه اللي مش انتي وانا ولا لو بس كنت لي لك بك فيك منك عليك ليك");
        add("fa", "Persian", arabic, "پچژگکیآئأ", "من تو را که از به با در این و است ما او شما آن هم یه یک نه همه هر چه چی کجا کی چرا اگر اگه ولی اما برای بی تا دل دلم عشق قلب قلبم شب روز وقت اینجا باز بود شد کن کرد می نمی هست نیست باش منو تورو رو دوست دارم داری خود مثل دیگه هنوز همیشه هیچ");
        add("ur", "Urdu", arabic, "ٹڈڑںےہھپچژگکیآئؤ", "میں ہے کے کی کو سے تم نے تو نہیں ہو تیرا تیری تیرے میرا میری میرے ہم مجھے تجھے یہ وہ اور کا کیا کیسے کہاں کیوں جب تب بھی ہی پر جو سب کچھ دل پیار رات دن اب یہاں پھر ہیں ہوں تھا تھی تھے رہا رہی نہ کوئی اس ایک");
        add("hi", "Hindi", UnicodeScript.DEVANAGARI, "", "है मैं तू के की को से में नहीं हो तेरा तेरी तेरे मेरा मेरी मेरे हम तुम मुझे तुझे ये वो यह वह और का क्या कैसे कहाँ क्यों जब तब तो भी ही ने पर जो सब कुछ दिल प्यार रात दिन अब यहाँ फिर हैं हूँ था थी थे रहा रही ना कोई इस उस एक");
        add("mr", "Marathi", UnicodeScript.DEVANAGARI, "ळ", "आहे मी तू माझ्या तुझ्या माझा माझी माझे तुझा तुझी तुझे आणि नाही हे हा ही ते तो ती मला तुला आम्ही तुम्ही का काय कसे कुठे जेव्हा तेव्हा पण जर तर सर्व काही मन प्रेम रात्र दिवस आता इथे पुन्हा होते होता होती आहेत असे एक या त्या च");
        add("el", "Greek", UnicodeScript.GREEK, null, "");
        add("he", "Hebrew", UnicodeScript.HEBREW, null, "");
        add("ka", "Georgian", UnicodeScript.GEORGIAN, null, "");
        add("bn", "Bengali", UnicodeScript.BENGALI, null, "");
        add("gu", "Gujarati", UnicodeScript.GUJARATI, null, "");
        add("kn", "Kannada", UnicodeScript.KANNADA, null, "");
        add("ta", "Tamil", UnicodeScript.TAMIL, null, "");
        add("te", "Telugu", UnicodeScript.TELUGU, null, "");
        add("th", "Thai", UnicodeScript.THAI, null, "");
        add("ja", "Japanese", UnicodeScript.HIRAGANA, null, "");
        add("ko", "Korean", UnicodeScript.HANGUL, null, "");
        add("zh", "Chinese", UnicodeScript.HAN, null, "");
        // ML Kit doesn't translate these, but without them they would pass for others: Serbian in Cyrillic letters, and
        // Japanese, Korean, and Hindi in Latin ones.
        add(null, null, cyrillic, "ђћјљњџи", "и у на с са до се си не то је да ја ти он она ми ви они ме те мене тебе мој моја моје твој твоја како што шта ко где кад када зашто али јер ако као само већ још увек никад никада све ништа љубав волим срце ноћ дан живот свет време ту сада опет више мало без за од по кроз пред под о код су био била бити ће ћу ћеш би бих имам имаш има хоћу желим знам могу сам смо сте тако тај тога тим није нисам или нема а из ли него ово овде данас пре");
        add(null, null, latin, "", "no wa ga wo ni de to mo ka na yo ne kara made boku kimi watashi ore anata kono sono ano nani dare doko itsu ima aishiteru suki koi yume kokoro sora hana namida yoru asa toki koto mono nai iru aru shite kitto zutto motto dake demo datte nara tte janai mirai sekai hikari subete hitotsu futari bokura kimi o ai");
        add(null, null, latin, "", "neo na nae neoui naui ne ni i eun neun reul eul ga e eseo hago geu uri sarang saranghae jigeum neol nal naega niga nega neoreul nareul ijen modu eopseo isseo anya haneul maeum bam deo jeo su geot neoneun naneun nan neon dasi neomu han wae mwo hago malhae gaseum nunmul");
        add(null, null, latin, "", "main mein tum tera teri tere mera meri mere dil pyar hai hain ho hoon ka ki ke ko se nahin nahi kya jo wo woh yeh ye aur hum mujhe tujhe kuch bhi hi to na raha rahi jab tab ab phir kabhi din raat ishq zindagi jaise kaise koi sab apna");
    }

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}]+(?:'[\\p{L}\\p{M}]+)*");
    /** What Serbian has and Russian doesn't. Macedonian has the last four too. */
    private static final Pattern SERBIAN = Pattern.compile("[ђћјљњџЂЋЈЉЊЏ]");

    /** The letters of one of these languages. */
    static UnicodeScript scriptOf(String code) {
        for (Known k : ALL) if (code.equals(k.code)) return k.script;
        return null;
    }

    /** How much better another language has to fit a line than the song's main one in the same letters. */
    private static final double OTHER = 2;

    private Languages() {
    }

    /** All of them, by name. */
    static List<Language> all() {
        List<Language> out = new ArrayList<>();
        for (Known k : ALL) if (k.code != null) out.add(new Language(k.code, k.name));
        out.sort((a, b) -> a.name.compareTo(b.name));
        return out;
    }

    /**
     * The letters that a line is written in, or null when it has none. A line in other letters often has English words
     * in it, so Latin ones count only when there's nothing else. With kana it's Hiragana, whatever else is there.
     */
    static UnicodeScript script(String line) {
        Map<UnicodeScript, Integer> count = new EnumMap<>(UnicodeScript.class);
        for (int i = 0, c; i < line.length(); i += Character.charCount(c)) {
            c = line.codePointAt(i);
            UnicodeScript s = UnicodeScript.of(c);
            if (!Character.isLetter(c) || s == UnicodeScript.COMMON || s == UnicodeScript.INHERITED) continue;
            if (s == UnicodeScript.HIRAGANA || s == UnicodeScript.KATAKANA) return UnicodeScript.HIRAGANA;
            count.merge(s, 1, Integer::sum);
        }
        UnicodeScript most = null;
        for (UnicodeScript s : count.keySet()) {
            if (most == null || most == UnicodeScript.LATIN || s != UnicodeScript.LATIN && count.get(s) > count.get(most)) most = s;
        }
        return most;
    }

    /** The code of each line's language. Null for a line without one, and for a language that isn't here. */
    static String[] of(List<LyricsLine> lines) {
        String[] out = new String[lines.size()];
        Map<UnicodeScript, Set<String>> texts = new EnumMap<>(UnicodeScript.class);
        for (LyricsLine l : lines) {
            UnicodeScript s = script(l.text);
            if (s != null) texts.computeIfAbsent(s, x -> new LinkedHashSet<>()).add(l.text);
        }
        // Japanese has lines without any kana, and hardly a song without them.
        UnicodeScript han = texts.containsKey(UnicodeScript.HIRAGANA) ? UnicodeScript.HIRAGANA : UnicodeScript.HAN;
        Map<String, String> found = new HashMap<>();
        texts.forEach((script, same) -> tellApart(script == UnicodeScript.HAN ? han : script, same, found));
        for (int i = 0; i < out.length; i++) out[i] = found.get(lines.get(i).text);
        return out;
    }

    /**
     * Whether a song's Cyrillic lines without a language are in Serbian. ML Kit doesn't have it, but it isn't written
     * like Russian in Latin letters. Many of its lines only have letters that both share, so the whole song decides.
     */
    static boolean serbian(List<LyricsLine> song) {
        for (LyricsLine l : song) if (SERBIAN.matcher(l.text).find()) return true;
        return false;
    }

    private static void tellApart(UnicodeScript script, Set<String> lines, Map<String, String> found) {
        List<Integer> languages = new ArrayList<>();
        for (int i = 0; i < ALL.size(); i++) if (ALL.get(i).script == script) languages.add(i);
        if (languages.size() == 1) for (String l : lines) found.put(l, ALL.get(languages.get(0)).code);
        if (languages.size() < 2) return;

        Map<String, Evidence> each = new LinkedHashMap<>();
        for (String l : lines) each.put(l, evidence(l, languages));
        // First the song's main language, then those that some of its lines fit much better.
        List<Integer> sung = new ArrayList<>();
        List<Evidence> rest = new ArrayList<>(each.values());
        while (true) {
            Evidence all = new Evidence();
            for (Evidence e : rest) all.add(e);
            int next = all.best(languages);
            if (!all.shows(next) || sung.contains(next)) break;
            sung.add(next);
            rest.removeIf(e -> e.fit[e.best(languages)] < e.fit[e.best(sung)] + OTHER);
            // One line alone that seems to be in another language is more often a mistake.
            if (rest.size() < 2 && lines.size() > 5) break;
        }
        if (!sung.isEmpty()) each.forEach((line, e) -> found.put(line, ALL.get(e.best(sung)).code));
    }

    /** What speaks for each language, in one line or in several. */
    private static final class Evidence {
        /** By the language's place in {@link #ALL}. */
        final double[] fit = new double[ALL.size()];
        int words;

        void add(Evidence other) {
            for (int i = 0; i < fit.length; i++) fit[i] += other.fit[i];
            words += other.words;
        }

        /** The one of these that fits best, or the first of several. */
        int best(List<Integer> languages) {
            int best = languages.get(0);
            for (int l : languages) if (fit[l] > fit[best]) best = l;
            return best;
        }

        /** Whether it's more than chance: a long text has a word or two of any language. */
        boolean shows(int language) {
            return fit[language] >= 1 && fit[language] >= words * 0.15;
        }
    }

    private static Evidence evidence(String line, List<Integer> languages) {
        Evidence e = new Evidence();
        String text = Normalizer.normalize(line, Normalizer.Form.NFC).toLowerCase(Locale.ROOT).replace('\u2019', '\'').replace("i\u0307", "i");
        List<String> words = new ArrayList<>();
        for (Matcher m = WORD.matcher(text); m.find(); ) words.add(m.group());
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            // La la la, and na na na, belong to no language.
            if (i > 0 && w.equals(words.get(i - 1)) || i + 1 < words.size() && w.equals(words.get(i + 1))) continue;
            e.words++;
            long known = WORDS.getOrDefault(w, 0L);
            for (int from = 0, to; (to = w.indexOf('\'', from)) > 0; from = to + 1) {
                known |= WORDS.getOrDefault(w.substring(from, to + 1), 0L) | WORDS.getOrDefault(w.substring(to + 1), 0L);
            }
            long spelled = -1;
            for (char c : w.toCharArray()) spelled &= LETTERS.getOrDefault(c, -1L);
            for (int l : languages) {
                if ((known >> l & 1) != 0) e.fit[l] += w.length() == 1 ? 0.5 : 1;
                if (spelled != -1 && spelled != 0) e.fit[l] += (spelled >> l & 1) != 0 ? 0.5 : -0.5;
            }
        }
        return e;
    }
}
