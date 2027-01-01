// Frozen original seed fingerprints. Never use these to populate a new database.
const kitchens = [
  'Cedar Kitchen|آشپزخانه سرو', 'Saffron House|خانه زعفران', 'Darband Grill|کباب دربند',
  'Basil Oven|تنور ریحان', 'Caspian Table|سفره خزر', 'Rosewater Cafe|کافه گلاب',
  'Parkway Deli|اغذیه پارک‌وی', 'Pomegranate Bistro|رستوران انار',
];
const dishes = [
  ['Saffron chicken kebab | جوجه کباب زعفرانی', 'Grilled chicken, rice and tomato | جوجه با برنج و گوجه', 248000],
  ['Margherita pizza | پیتزا مارگاریتا', 'Tomato, basil and mozzarella | گوجه، ریحان و موزارلا', 210000],
  ['Koobideh kebab | کباب کوبیده', 'Charcoal beef skewers | کباب گوشت زغالی', 275000],
  ['Herb stew | قورمه‌سبزی', 'Slow-cooked herbs and kidney beans | خورش سبزی با لوبیا قرمز', 180000],
  ['Barberry rice | زرشک‌پلو', 'Saffron rice with roast chicken | برنج زعفرانی با مرغ', 195000],
  ['Eggplant dip | کشک بادمجان', 'Roasted eggplant and mint | بادمجان کبابی و نعناع', 128000],
];
const neighborhoods = [
  'Tajrish | تجریش', 'Vanak | ونک', 'Yousefabad | یوسف‌آباد', 'Saadatabad | سعادت‌آباد',
];

export const legacyCatalog = neighborhoods.flatMap((address, branch) =>
  kitchens.map((name, index) => {
    const id = branch * kitchens.length + index + 1;
    return {
      id,
      name: name.replace('|', ' | '),
      description: 'From our neighborhood kitchen | از آشپزخانه محله ما',
      address,
      open: index === 7 ? 0 : 1,
      ownerPhone: id === 1 ? '+989120000003' : id === 2 ? '+989120000005' : null,
      foods: dishes.map(([name, description, price], dish) => ({
        id: (id - 1) * dishes.length + dish + 1,
        name, description, price: price + branch * 5000,
        available: dish === 5 && index % 2 === 0 ? 0 : 1,
        deleted: 0,
      })),
    };
  }));
