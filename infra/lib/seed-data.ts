// Sample catalog and delivery areas loaded once, when the stack is first created.
// Prices and fees are in paise (₹1 = 100). Change or remove these in the admin screen afterwards.

type Product = [id: string, sku: string, title: string, category: string, unit: string, price: number, stock: number, emoji: string];

const products: Product[] = [
  ['p-banana', 'FRU-001', 'Banana (Robusta)', 'Fruits', '1 dozen', 6000, 40, '🍌'],
  ['p-apple', 'FRU-002', 'Apple (Shimla)', 'Fruits', '1 kg', 18000, 25, '🍎'],
  ['p-mango', 'FRU-003', 'Mango (Banganapalli)', 'Fruits', '1 kg', 12000, 0, '🥭'],
  ['p-tomato', 'VEG-001', 'Tomato', 'Vegetables', '1 kg', 4000, 60, '🍅'],
  ['p-onion', 'VEG-002', 'Onion', 'Vegetables', '1 kg', 3500, 80, '🧅'],
  ['p-potato', 'VEG-003', 'Potato', 'Vegetables', '1 kg', 3000, 80, '🥔'],
  ['p-carrot', 'VEG-004', 'Carrot', 'Vegetables', '500 g', 3200, 30, '🥕'],
  ['p-milk', 'DAI-001', 'Toned Milk', 'Dairy & Eggs', '500 ml', 2800, 50, '🥛'],
  ['p-curd', 'DAI-002', 'Curd', 'Dairy & Eggs', '400 g', 3500, 30, '🥣'],
  ['p-eggs', 'DAI-003', 'Eggs', 'Dairy & Eggs', '6 pack', 4800, 40, '🥚'],
  ['p-rice', 'STA-001', 'Sona Masoori Rice', 'Staples', '5 kg', 32000, 20, '🍚'],
  ['p-atta', 'STA-002', 'Whole Wheat Atta', 'Staples', '5 kg', 24500, 20, '🌾'],
  ['p-dal', 'STA-003', 'Toor Dal', 'Staples', '1 kg', 16000, 35, '🫘'],
  ['p-oil', 'STA-004', 'Sunflower Oil', 'Staples', '1 L', 14500, 30, '🫗'],
  ['p-tea', 'BEV-001', 'Tea Powder', 'Beverages', '250 g', 13000, 25, '🍵'],
  ['p-bread', 'BAK-001', 'Whole Wheat Bread', 'Bakery', '400 g', 5000, 15, '🍞'],
];

const pins: [pin: string, deliveryFee: number, eta: string][] = [
  ['560001', 3000, 'Same day, 4-8 pm'],
  ['560034', 4000, 'Same day, 4-8 pm'],
  ['560102', 5000, 'Next day, 9 am-1 pm'],
];

/** The sample records, in the format DynamoDB expects, as one all-or-nothing write. */
export function seedWrites(tableName: string) {
  const now = '2026-01-01T00:00:00.000Z';
  const productPuts = products.map(([id, sku, title, category, unit, price, stock, emoji]) => ({
    Put: {
      TableName: tableName,
      Item: {
        pk: { S: 'PRODUCT' }, sk: { S: id }, sku: { S: sku }, title: { S: title }, category: { S: category },
        unit: { S: unit }, price: { N: String(price) }, stock: { N: String(stock) }, emoji: { S: emoji },
        imageUrl: { S: '' }, active: { BOOL: true }, updatedAt: { S: now },
      },
    },
  }));
  const pinPuts = pins.map(([pin, deliveryFee, eta]) => ({
    Put: {
      TableName: tableName,
      Item: {
        pk: { S: 'PIN' }, sk: { S: pin }, deliveryFee: { N: String(deliveryFee) }, eta: { S: eta },
        active: { BOOL: true }, updatedAt: { S: now },
      },
    },
  }));
  return [...productPuts, ...pinPuts];
}
