const demoAccounts = [
  ['customer', 'Nika Ahmadi'], ['driver', 'Arman Kazemi'], ['restaurant', 'Cedar Kitchen'],
  ['courier', 'Sara Moradi'], ['restaurant', 'Saffron House'], ['customer', 'Kian Rahimi'],
];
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

export function seed(db) {
  const account = db.prepare('INSERT INTO accounts(phone, role, name) VALUES (?, ?, ?)');
  const owners = demoAccounts.map(([role, name], index) =>
    account.run(`+98912000000${index + 1}`, role, name).lastInsertRowid);
  const restaurant = db.prepare('INSERT INTO restaurants(owner, name, description, address, open, updated_at) VALUES (?, ?, ?, ?, ?, ?)');
  const food = db.prepare('INSERT INTO foods(restaurant_id, name, description, price, available) VALUES (?, ?, ?, ?, ?)');
  for (const [branch, address] of neighborhoods.entries()) {
    for (const [index, name] of kitchens.entries()) {
      const owner = branch === 0 ? [owners[2], owners[4]][index] ?? null : null;
      const id = restaurant.run(owner, name.replace('|', ' | '),
        'From our neighborhood kitchen | از آشپزخانه محله ما', address, index === 7 ? 0 : 1, Date.now()).lastInsertRowid;
      for (const [dish, [title, description, price]] of dishes.entries()) {
        food.run(id, title, description, price + branch * 5000, dish === 5 && index % 2 === 0 ? 0 : 1);
      }
    }
  }
}
