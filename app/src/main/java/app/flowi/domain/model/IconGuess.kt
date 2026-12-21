package app.flowi.domain.model

import java.util.Locale

/**
 * The icon of a category that has none chosen: read from its name, in any of
 * the app's languages. A word ending in * also matches longer words
 * ("grocer*" = "Groceries"); Chinese is matched anywhere in the name, because
 * it has no spaces. The first line that fits wins, so the narrow ones come first.
 */
object IconGuess {
    private val WORDS: List<Pair<String, String>> = listOf(
        "groceries" to "grocer* supermarket* market lebensmittel* einkauf продукт* супермаркет* potravin* بقالة 杂货 超市 买菜",
        "coffee" to "coffee* cafe café kaffee* кава каву кав'ярн* кав’ярн* káva kávy kaviar* قهوة مقهى 咖啡",
        "drink" to "alcohol bar bars pub beer wine drinks bier wein* алкогол* пиво вино бар alkohol* pivo víno مشروبات 酒",
        "food" to "food eat* restaurant* lunch* dinner* breakfast* takeaway delivery essen restaurants mittag* їжа їжу харч* ресторан* обід* кафе доставк* jedlo jedla strava reštaurác* obed* donášk* طعام أكل الطعام مطعم مطاعم 餐 食 饭 吃 外卖",
        "fuel" to "fuel gas petrol gasoline benzin* tanken sprit пальн* бензин* палив* заправк* palivo وقود بنزين 加油 汽油",
        "repair" to "repair* maintenance tools reparatur* werkzeug* renovier* ремонт* інструмент* oprav* údržb* náradi* صيانة إصلاح 维修 修理",
        "car" to "car cars auto autos parking kfz parken авто машин* парковк* автомоб* parkovan* سيارة السيارة 汽车 停车 车",
        "bus" to "transport* bus train taxi uber bolt metro commut* verkehr* bahn öpnv fahrt* транспорт* автобус* поїзд* таксі метро проїзд* doprav* vlak* mhd النقل نقل مواصلات المواصلات تاكسي 交通 公交 地铁 出租",
        "travel" to "travel* trip trips holiday* vacation* flight* hotel* reise* urlaub* flug* подорож* відпустк* мандр* готел* cestovan* dovolen* výlet* let letenk* سفر السفر عطلة رحلة 旅行 旅游 度假 机票",
        "home" to "home house housing rent mortgage apartment flat wohnung* miete haus wohnen hypothek* furniture möbel* дім дому житло оренд* квартир* будин* іпотек* меблі byt bývan* nájom* dom domov domácnos* hypotéka السكن سكن المنزل منزل إيجار الإيجار بيت 房 住 家居",
        "internet" to "internet wifi wi-fi broadband hosting інтернет* إنترنت الإنترنت 网络 宽带",
        "phone" to "phone* mobile telefon* handy* телефон* мобіль* зв'язок зв’язок mobil* هاتف الهاتف 电话 手机 话费",
        "bolt" to "utilit* electric* energy power heating water strom energie heizung* wasser nebenkosten комунал* електр* світло опален* вода energ* elektr* kúren* voda كهرباء ماء فواتير 水电 电费 燃气",
        "repeat" to "subscription* netflix spotify abo abos abonnement* підписк* передплат* predplatn* اشتراك* الاشتراكات 订阅 会员",
        "umbrella" to "insurance* versicherung* страхов* страхув* poisten* poistk* تأمين التأمين 保险",
        "shield" to "emergency reserve* safety notgroschen rücklage* notfall* резерв* подушк* аварійн* rezerv* núdzov* طوارئ الطوارئ احتياطي 应急 备用",
        "invest" to "invest* stocks shares etf crypto* aktien krypto* інвест* акції крипто* akcie استثمار* الاستثمار 投资 股票 基金",
        "savings" to "saving* sparen ersparnis* spar* заощад* накопич* збереж* úspor* sporen* ادخار الادخار مدخرات توفير 储蓄 存款 存钱",
        "bill" to "bill bills tax taxes fee fees fine* documents steuer* gebühr* rechnung* податк* рахунк* штраф* документ* dane daň* poplat* faktúr* účty ضرائب رسوم 税 账单 费用",
        "health" to "health* doctor* medic* pharmac* dentist* hospital* gesundheit* arzt* apotheke* zahn* здоров* лікар* ліки аптек* медиц* стоматолог* zdrav* lekár* liek* zubár* صحة الصحة طبيب دواء صيدلية 健康 医 药",
        "sport" to "sport* gym fitness yoga training fitnessstudio спорт* спортзал* фітнес* тренув* posilňov* cvičen* رياضة الرياضة نادي 运动 健身",
        "beauty" to "beauty hair* barber* cosmetic* salon friseur* kosmetik* pflege краса красу перукар* космет* манікюр* догляд* kaderní* kozmetik* krása جمال حلاق عناية 美容 理发 化妆",
        "clothes" to "cloth* shoes fashion kleid* schuhe mode одяг* взутт* oblečen* topánk* obuv ملابس أحذية 衣 鞋 服装",
        "gift" to "gift* present* birthday* geschenk* geburtstag* подарун* подарк* свят* darček* narodenin* هدايا هدية 礼物 礼品 生日",
        "kids" to "kid kids child* baby kinder* kind schule kindergarten діти дітям дитин* садок школ* deti dieťa dets* škôlk* أطفال الأطفال مدرسة 孩子 儿童 宝宝",
        "pet" to "pet pets dog* cat cats vet haustier* hund* katze* tierarzt тварин* собак* кіт кот* ветеринар* zvierat* pes mačk* حيوانات كلب قطة 宠物 狗 猫",
        "book" to "book* education course* stud* school university learn* buch bücher bildung* kurs* uni книг* книж* освіт* навчан* курс* універ* knih* vzdel* štúdi* škol* تعليم التعليم كتب دراسة 书 教育 学习 课",
        "music" to "music* concert* musik* konzert* музик* концерт* hudb* koncert* موسيقى 音乐",
        "ticket" to "cinema movie* theatre theater event* ticket* kino кіно театр* квит* divadl* vstupen* سينما تذاكر 电影 演出 门票",
        "games" to "fun entertain* game* leisure hobby hobbies spaß freizeit* unterhaltung* spiel* розваг* ігри гра хобі дозвілл* zábav* hry hra voľný ترفيه الترفيه ألعاب 娱乐 游戏 休闲",
        "work" to "work* business office arbeit* büro beruf* робот* бізнес* офіс* prác* podnikan* kancel* عمل العمل مكتب 工作 办公",
        "heart" to "charity donat* family love spende* familie благодій* донат* зсу сім'* сім’* род* charit* rodin* تبرع* صدقة عائلة العائلة 慈善 捐 家庭",
        "shopping" to "shopping shop amazon online electronics einkäufe* elektronik покупк* шопінг техніка nákup* elektronika تسوق التسوق 购物 网购",
        "coins" to "debt* loan* credit* cash kredit* schuld* bargeld борг* кредит* готівк* dlh* úver* pôžičk* hotovos* ديون قرض 债 贷款 现金",
    )

    private val exact = HashMap<String, String>()
    private val starts = ArrayList<Pair<String, String>>()
    private val anywhere = ArrayList<Pair<String, String>>()
    private val rank: Map<String, Int> = WORDS.mapIndexed { i, (key, _) -> key to i }.toMap()

    init {
        WORDS.forEach { (key, words) ->
            words.split(' ').forEach { w ->
                when {
                    w.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } -> anywhere += w to key
                    w.endsWith("*") -> starts += w.dropLast(1) to key
                    else -> exact.putIfAbsent(w, key)
                }
            }
        }
    }

    /** An icon key; "tag" when the name says nothing. */
    fun of(name: String, kind: CategoryKind = CategoryKind.SPENDING): String {
        val low = name.lowercase(Locale.ROOT)
        val words = low.split(Regex("[^\\p{L}\\p{N}'’-]+")).filter { it.isNotEmpty() }
        val found = words.mapNotNull { exact[it] } +
            starts.filter { (s, _) -> words.any { it.startsWith(s) } }.map { it.second } +
            anywhere.filter { (s, _) -> s in low }.map { it.second }
        return found.minByOrNull { rank.getValue(it) } ?: if (kind == CategoryKind.SAVING) "savings" else "tag"
    }
}

/** The icon to show: the chosen one, or one that fits the name. */
val Category.iconKey: String get() = icon.ifEmpty { if (isUnallocated) "wallet" else IconGuess.of(name, kind) }
