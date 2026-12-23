/* Opens Razorpay's window and passes its signed answer to our server. Nothing
   here decides that a booking is paid: the server checks with Razorpay. */
(function () {
  'use strict';
  var button = document.getElementById('pay');
  var error = document.getElementById('pay-error');
  var form = document.getElementById('finish');
  if (!button) return;

  function meta(name) { return document.querySelector('meta[name="' + name + '"]').content; }
  function busy(on) { button.disabled = on; button.classList.toggle('is-disabled', on); }

  button.addEventListener('click', async function () {
    error.textContent = '';
    if (typeof Razorpay === 'undefined') {
      error.textContent = 'Razorpay\'s payment window could not load. Check your connection or ad blocker, then reload.';
      return;
    }
    busy(true);
    try {
      var headers = { 'Accept': 'application/json' };
      headers[meta('_csrf_header')] = meta('_csrf');
      var res = await fetch(button.dataset.order, { method: 'POST', headers: headers });
      var order = await res.json();
      if (!res.ok) { error.textContent = order.message; busy(false); return; }

      var paid = false;
      var checkout = new Razorpay({
        key: order.keyId, order_id: order.orderId, amount: order.amount, currency: order.currency,
        name: 'SlotSpace', description: order.description, theme: { color: '#2B6BFF' },
        handler: function (answer) {
          paid = true;
          ['razorpay_order_id', 'razorpay_payment_id', 'razorpay_signature'].forEach(function (k) {
            form.elements[k].value = answer[k];
          });
          form.submit();
        },
        modal: { ondismiss: function () { if (!paid) busy(false); } }
      });
      checkout.on('payment.failed', function (r) {
        error.textContent = (r.error && r.error.description) || 'That attempt did not go through.';
      });
      checkout.open();
    } catch (e) {
      error.textContent = 'We could not reach the server. Nothing was charged. Please try again.';
      busy(false);
    }
  });
})();
