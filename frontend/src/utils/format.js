// Money arrives from the API in paise (₹1 = 100).
export function rupees(paise) {
  const value = (paise || 0) / 100;
  return new Intl.NumberFormat('en-IN', {
    style: 'currency',
    currency: 'INR',
    minimumFractionDigits: Number.isInteger(value) ? 0 : 2,
  }).format(value);
}

export function dateTime(iso) {
  if (!iso) return '';
  return new Date(iso).toLocaleString('en-IN', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' });
}

export const STATUSES = ['PLACED', 'ACCEPTED', 'PACKED', 'DISPATCHED', 'DELIVERED'];

export const STATUS_LABEL = {
  PLACED: 'Placed',
  ACCEPTED: 'Accepted',
  PACKED: 'Packed',
  DISPATCHED: 'Out for delivery',
  DELIVERED: 'Delivered',
  CANCELLED: 'Cancelled',
};

export const REASON_LABEL = {
  WRONG_ITEM: 'I got the wrong item',
  DAMAGED: 'An item was damaged',
  EXPIRED: 'An item was expired',
  MISSING_ITEM: 'An item was missing',
  NOT_DELIVERED: 'My order was not delivered',
  PAYMENT: 'A problem with payment',
};

export const DECISION_LABEL = { REFUND: 'Refund', REPLACEMENT: 'Replacement', REJECTED: 'Not accepted' };
