/**
 * Stripe card tokenisation for course enrollment (card number / Elements → payment method).
 *
 * Kept apart from enrollment-api.ts so an Apple store build can drop it as a whole
 * (scripts/store-build/store-build.config.mjs): card payment code inside an App Store
 * binary is a Guideline 2.5.19 rejection even when the UI is hidden on iOS.
 */

declare global {
  interface Window {
    Stripe?: (publishableKey: string) => any;
  }
}

/**
 * Create Stripe payment method
 * @param cardDetails - Card details for payment method creation
 * @param publishableKey - Stripe publishable key
 * @returns Promise<any>
 */
export const createStripePaymentMethod = async (
  cardDetails: {
    number: string;
    exp_month: number;
    exp_year: number;
    cvc: string;
  },
  publishableKey: string
): Promise<any> => {
  try {
    // Load Stripe.js dynamically
    const stripe = await loadStripe(publishableKey);
    if (!stripe) {
      throw new Error("Failed to load Stripe");
    }

    // Create payment method
    const { paymentMethod, error } = await stripe.createPaymentMethod({
      type: "card",
      card: {
        number: cardDetails.number,
        exp_month: cardDetails.exp_month,
        exp_year: cardDetails.exp_year,
        cvc: cardDetails.cvc,
      },
    });

    if (error) {
      throw new Error(error.message);
    }

    return paymentMethod;
  } catch (error) {
    throw error;
  }
};

/**
 * Create Stripe payment method using Elements
 * @param elements - Stripe Elements instance
 * @param cardElement - Stripe Card Element instance
 * @returns Promise<any>
 */
export const createStripePaymentMethodWithElements = async (
  stripe: any,
  cardElement: any
): Promise<any> => {
  try {
    if (!stripe || !cardElement) {
      throw new Error("Stripe instance or card element not provided");
    }

    const { paymentMethod, error } = await stripe.createPaymentMethod({
      type: "card",
      card: cardElement,
    });

    if (error) {
      throw new Error(error.message);
    }

    return paymentMethod;
  } catch (error) {
    throw error;
  }
};

/**
 * Create Stripe Elements instance
 * @param publishableKey - Stripe publishable key
 * @returns Promise<any>
 */
export const createStripeElements = async (publishableKey: string) => {
  try {
    const stripe = await loadStripe(publishableKey);

    if (!stripe) {
      throw new Error("Failed to load Stripe");
    }

    const elements = stripe.elements();
    return elements;
  } catch (error) {
    throw error;
  }
};

/**
 * Load Stripe.js dynamically
 */
const loadStripe = async (publishableKey: string) => {
  try {
    // Check if Stripe is already loaded
    if (window.Stripe) {
      return window.Stripe(publishableKey);
    }

    // Load Stripe.js script
    const script = document.createElement("script");
    script.src = "https://js.stripe.com/v3/";
    script.async = true;

    return new Promise((resolve, reject) => {
      script.onload = () => {
        if (window.Stripe) {
          const stripe = window.Stripe(publishableKey);
          resolve(stripe);
        } else {
          reject(new Error("Stripe failed to load"));
        }
      };
      script.onerror = () => {
        reject(new Error("Failed to load Stripe script"));
      };
      document.head.appendChild(script);
    });
  } catch (error) {
    throw error;
  }
};
