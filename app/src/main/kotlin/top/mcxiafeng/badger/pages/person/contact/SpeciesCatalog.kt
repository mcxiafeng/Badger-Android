package top.mcxiafeng.badger.pages.person.contact

import top.mcxiafeng.badger.utils.CatalogEntry
import top.mcxiafeng.badger.utils.SortedCatalog

/**
 * 种族预设目录。
 *
 * 记录的是「这位联系人是哪种物种或角色设定」，通常只取一个值。这里只维护数据：
 * 新增预设时在对应类别一行里加一项即可，分组、搜索会随之更新；目录里没有的写法由用户通过搜索框自定义。
 * 每项的别名只放同义写法（狗 → 犬）和英文名，更具体的物种（如赤狐）单独成项。
 */
internal object SpeciesCatalog {
    // 目录项声明在下方；这里延迟求值，保证读取时各项已经初始化。
    val entries: List<CatalogEntry> by lazy {
        listOf(
            // 犬科
            WOLF, FOX, RED_FOX, FENNEC, ARCTIC_FOX, DOG, HUSKY, SHIBA, SHEPHERD, CORGI, AKITA, COYOTE, HYENA, AFRICAN_WILD_DOG,
            // 猫科
            CAT, TIGER, LION, LEOPARD, SNOW_LEOPARD, LYNX,
            // 熊与小型兽
            BEAR, PANDA, RED_PANDA, POLAR_BEAR, BADGER, OTTER, SEAL, RACCOON, FERRET, RABBIT, MOUSE, HAMSTER, SQUIRREL, BAT,
            // 龙与爬行
            DRAGON, EASTERN_DRAGON, DINOSAUR, LIZARD, CROCODILE, SNAKE,
            // 水生
            SHARK, ORCA, DOLPHIN, AXOLOTL,
            // 鸟类
            BIRD, RAVEN, EAGLE, OWL, PENGUIN,
            // 其他兽类
            HORSE, DEER, COW, SHEEP, GOAT, ALPACA, PIG, MONKEY, KANGAROO, MEERKAT,
            // 人类与设定
            HUMAN, ELF, DEMON, ANGEL, PROTOGEN, ROBOT, XENOMORPH, ALIEN, UNDEAD, SLIME, HYBRID,
        )
    }

    /** 列表使用的目录：按拼音首字母分组，供搜索与字母索引使用。 */
    val sorted: SortedCatalog by lazy { SortedCatalog(entries) }

    private val WOLF = CatalogEntry("狼", listOf("wolf"))
    private val FOX = CatalogEntry("狐狸", listOf("fox"))
    private val RED_FOX = CatalogEntry("赤狐", listOf("红狐", "red fox"))
    private val FENNEC = CatalogEntry("耳廓狐", listOf("大耳狐", "fennec"))
    private val ARCTIC_FOX = CatalogEntry("北极狐", listOf("白狐", "arctic fox"))
    private val DOG = CatalogEntry("犬", listOf("狗", "狗狗", "dog"))
    private val HUSKY = CatalogEntry("哈士奇", listOf("二哈", "husky"))
    private val SHIBA = CatalogEntry("柴犬", listOf("shiba"))
    private val SHEPHERD = CatalogEntry("牧羊犬", listOf("德牧", "边牧", "shepherd"))
    private val CORGI = CatalogEntry("柯基", listOf("corgi"))
    private val AKITA = CatalogEntry("秋田犬", listOf("akita"))
    private val COYOTE = CatalogEntry("郊狼", listOf("coyote"))
    private val HYENA = CatalogEntry("鬣狗", listOf("土狼", "hyena"))
    private val AFRICAN_WILD_DOG = CatalogEntry("非洲野犬", listOf("野犬", "african wild dog"))
    private val CAT = CatalogEntry("猫", listOf("家猫", "猫猫", "cat", "kitty"))
    private val TIGER = CatalogEntry("虎", listOf("老虎", "tiger"))
    private val LION = CatalogEntry("狮", listOf("狮子", "lion"))
    private val LEOPARD = CatalogEntry("豹", listOf("花豹", "leopard"))
    private val SNOW_LEOPARD = CatalogEntry("雪豹", listOf("snow leopard"))
    private val LYNX = CatalogEntry("猞猁", listOf("lynx"))
    private val BEAR = CatalogEntry("熊", listOf("棕熊", "灰熊", "bear"))
    private val PANDA = CatalogEntry("熊猫", listOf("滚滚", "panda"))
    private val RED_PANDA = CatalogEntry("小熊猫", listOf("红熊猫", "red panda"))
    private val POLAR_BEAR = CatalogEntry("北极熊", listOf("白熊", "polar bear"))
    private val BADGER = CatalogEntry("獾", listOf("badger"))
    private val OTTER = CatalogEntry("水獭", listOf("otter"))
    private val SEAL = CatalogEntry("海豹", listOf("seal"))
    private val RACCOON = CatalogEntry("浣熊", listOf("raccoon"))
    private val FERRET = CatalogEntry("貂", listOf("雪貂", "ferret"))
    private val RABBIT = CatalogEntry("兔", listOf("兔子", "兔兔", "rabbit", "bunny"))
    private val MOUSE = CatalogEntry("鼠", listOf("老鼠", "鼠鼠", "mouse", "rat"))
    private val HAMSTER = CatalogEntry("仓鼠", listOf("hamster"))
    private val SQUIRREL = CatalogEntry("松鼠", listOf("squirrel"))
    private val BAT = CatalogEntry("蝙蝠", listOf("bat"))
    private val DRAGON = CatalogEntry("龙", listOf("西方龙", "dragon"))
    private val EASTERN_DRAGON = CatalogEntry("东方龙", listOf("中国龙", "eastern dragon", "loong"))
    private val DINOSAUR = CatalogEntry("恐龙", listOf("dinosaur", "dino"))
    private val LIZARD = CatalogEntry("蜥蜴", listOf("lizard"))
    private val CROCODILE = CatalogEntry("鳄鱼", listOf("crocodile"))
    private val SNAKE = CatalogEntry("蛇", listOf("snake"))
    private val SHARK = CatalogEntry("鲨鱼", listOf("shark"))
    private val ORCA = CatalogEntry("虎鲸", listOf("逆戟鲸", "orca"))
    private val DOLPHIN = CatalogEntry("海豚", listOf("dolphin"))
    private val AXOLOTL = CatalogEntry("美西螈", listOf("六角恐龙", "axolotl"))
    private val BIRD = CatalogEntry("鸟", listOf("鸟类", "鸟人", "bird", "avian"))
    private val RAVEN = CatalogEntry("渡鸦", listOf("乌鸦", "raven", "crow"))
    private val EAGLE = CatalogEntry("鹰", listOf("老鹰", "eagle"))
    private val OWL = CatalogEntry("猫头鹰", listOf("owl"))
    private val PENGUIN = CatalogEntry("企鹅", listOf("penguin"))
    private val HORSE = CatalogEntry("马", listOf("小马", "horse", "pony"))
    private val DEER = CatalogEntry("鹿", listOf("驯鹿", "deer"))
    private val COW = CatalogEntry("牛", listOf("奶牛", "cow", "bull"))
    private val SHEEP = CatalogEntry("羊", listOf("绵羊", "sheep"))
    private val GOAT = CatalogEntry("山羊", listOf("goat"))
    private val ALPACA = CatalogEntry("羊驼", listOf("alpaca"))
    private val PIG = CatalogEntry("猪", listOf("猪猪", "pig"))
    private val MONKEY = CatalogEntry("猴", listOf("猴子", "monkey"))
    private val KANGAROO = CatalogEntry("袋鼠", listOf("kangaroo"))
    private val MEERKAT = CatalogEntry("狐獴", listOf("猫鼬", "meerkat"))
    private val HUMAN = CatalogEntry("人类", listOf("human"))
    private val ELF = CatalogEntry("精灵", listOf("elf"))
    private val DEMON = CatalogEntry("恶魔", listOf("demon"))
    private val ANGEL = CatalogEntry("天使", listOf("angel"))
    private val PROTOGEN = CatalogEntry("原型机", listOf("protogen"))
    private val ROBOT = CatalogEntry("机械体", listOf("机器人", "robot", "android"))
    private val XENOMORPH = CatalogEntry("异形", listOf("xenomorph"))
    private val ALIEN = CatalogEntry("外星人", listOf("alien"))
    private val UNDEAD = CatalogEntry("亡灵", listOf("骷髅", "undead", "skeleton"))
    private val SLIME = CatalogEntry("史莱姆", listOf("slime"))
    private val HYBRID = CatalogEntry("混种", listOf("混合", "hybrid"))
}
