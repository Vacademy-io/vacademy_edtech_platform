import React, { useState, useEffect, useRef, useCallback } from "react";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Loader2, Lock, CheckCircle } from "lucide-react";
import { EnvelopeSimple } from "phosphor-react";
import { SiStripe } from "react-icons/si";
import {
  fetchEnrollmentDetails,
  getPaymentOptions,
  getPaymentPlans,
  formatCurrency,
  handlePaymentForEnrollment,
  fetchPaymentGatewayDetails,
  createStripePaymentMethodWithElements,
  validateAndSanitizeEmail,
  type EnrollmentResponse,
  type PaymentOption,
  type PaymentPlan,
} from "../../-services/enrollment-api";
import { MyButton } from "@/components/design-system/button";
import { EnrollmentSuccessDialog } from "./EnrollmentSuccessDialog";
import { EnrollmentPendingDialog } from "./EnrollmentPendingDialog";
import { EnrollmentPendingApprovalDialog } from "./EnrollmentPendingApprovalDialog";

// TypeScript declarations for Stripe
declare global {
  interface Window {
    Stripe?: (publishableKey: string) => any;
  }
}

interface OneTimePaymentDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  packageSessionId: string;
  instituteId: string;
  token: string;
  courseTitle?: string;
  inviteCode?: string;
  onEnrollmentSuccess?: () => void;
}

export const OneTimePaymentDialog: React.FC<OneTimePaymentDialogProps> = ({
  open,
  onOpenChange,
  packageSessionId,
  instituteId,
  token,
  courseTitle = "Course",
  inviteCode = "default",
  onEnrollmentSuccess,
}) => {
  const [enrollmentData, setEnrollmentData] = useState<EnrollmentResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [selectedPaymentOption, setSelectedPaymentOption] = useState<PaymentOption | null>(null);
  const [selectedPaymentPlan, setSelectedPaymentPlan] = useState<PaymentPlan | null>(null);
  const [processingPayment, setProcessingPayment] = useState(false);
  const [step, setStep] = useState<'select' | 'email' | 'payment'>('select');
  const [email, setEmail] = useState('');
  const [validationError, setValidationError] = useState<string>('');
  const [showSuccessDialog, setShowSuccessDialog] = useState(false);
  const [showPendingDialog, setShowPendingDialog] = useState(false);
  const [showPendingApprovalDialog, setShowPendingApprovalDialog] = useState(false);
  
  // Stripe Elements state
  const [stripe, setStripe] = useState<any>(null);
  const [stripeElements, setStripeElements] = useState<any>(null);
  const [cardElement, setCardElement] = useState<any>(null);
  const [cardElementError, setCardElementError] = useState<string>('');
  const [cardElementReady, setCardElementReady] = useState<boolean>(false);
  const cardElementRef = useRef<HTMLDivElement>(null);

  // Fetch enrollment data when dialog opens
  useEffect(() => {
    if (open && packageSessionId) {
      fetchEnrollmentData();
    }
  }, [open, packageSessionId]);

  // Auto-select first payment option but let user choose plan
  useEffect(() => {
    if (enrollmentData && !selectedPaymentOption) {
      const paymentOptions = getPaymentOptions(enrollmentData);
      const oneTimeOptions = paymentOptions.filter(option => 
        option.payment_option_type === 'ONE_TIME'
      );
      
      if (oneTimeOptions.length > 0) {
        const option = oneTimeOptions[0];
        setSelectedPaymentOption(option);
        // Don't auto-select plan - let user choose from available plans
      }
    }
  }, [enrollmentData, selectedPaymentOption]);

  // Simple loadStripe function
  const loadStripe = useCallback(async (publishableKey: string) => {
    try {
      // Check if Stripe is already loaded
      if (window.Stripe) {
        return window.Stripe(publishableKey);
      }

      // Load Stripe.js script
      const script = document.createElement('script');
      script.src = 'https://js.stripe.com/v3/';
      script.async = true;
      
      return new Promise((resolve, reject) => {
        script.onload = () => {
          if (window.Stripe) {
            const stripe = window.Stripe(publishableKey);
            resolve(stripe);
          } else {
            reject(new Error('Stripe failed to load'));
          }
        };
        script.onerror = () => {
          reject(new Error('Failed to load Stripe script'));
        };
        document.head.appendChild(script);
      });
    } catch (error) {
      throw error;
    }
  }, []);

  // Initialize Stripe Elements when payment gateway data is loaded
  useEffect(() => {
    const initializeStripeElements = async () => {
      if (enrollmentData && cardElementRef.current && step === 'payment') {
        // Clear any previous errors when starting initialization
        setCardElementError('');
        
        try {
          // Fetch payment gateway details
          const paymentGatewayData = await fetchPaymentGatewayDetails(instituteId, 'STRIPE', token);
          
          let stripeInstance = stripe;
          
          // Load Stripe if not already loaded
          if (!stripeInstance) {
            stripeInstance = await loadStripe(paymentGatewayData.publishableKey);
            setStripe(stripeInstance);
          }
          
          // Create elements if not already created
          let elements = stripeElements;
          if (!elements) {
            elements = (stripeInstance as any).elements();
            setStripeElements(elements);
          }
          
          // Clean up existing card element if it exists
          if (cardElement) {
            try {
              cardElement.destroy();
            } catch (destroyError) {
              // Ignore destroy errors
            }
            setCardElement(null);
            setCardElementReady(false);
          }
          
          // Create new card element
          const card = elements.create('card', {
            style: {
              base: {
                fontSize: '16px',
                color: '#374151',
                fontFamily: '-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif',
                '::placeholder': {
                  color: '#9CA3AF',
                },
                padding: '8px 0',
              },
              invalid: {
                color: '#DC2626',
              },
            },
            hidePostalCode: true,
          });
          
          // Set card element immediately
          setCardElement(card);
          
          // Mount card element with a small delay to ensure DOM is ready
          setTimeout(() => {
            if (cardElementRef.current && card) {
              card.mount(cardElementRef.current);
              
              // Set up event listeners
              card.on('ready', () => {
                setCardElementReady(true);
                setCardElementError('');
              });
              
              card.on('change', (event: any) => {
                if (event.error) {
                  setCardElementError(event.error.message);
                } else {
                  setCardElementError('');
                }
              });
            }
          }, 100);
          
        } catch (error) {
          console.error('Stripe initialization error:', error);
          setCardElementError('Failed to load payment form. Please refresh and try again.');
        }
      }
    };

    initializeStripeElements();
  }, [enrollmentData, stripe, stripeElements, step, open, loadStripe, instituteId, token]);

  const fetchEnrollmentData = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetchEnrollmentDetails(inviteCode, instituteId, packageSessionId, token);
      setEnrollmentData(data);
      
      // Auto-select first payment option but let user choose plan
      const paymentOptions = getPaymentOptions(data);
      if (paymentOptions.length > 0) {
        const firstOption = paymentOptions[0];
        setSelectedPaymentOption(firstOption);
        // Don't auto-select plan - let user choose from available plans
      }
    } catch (err) {
      setError("Failed to load payment options. Please try again.");
    } finally {
      setLoading(false);
    }
  };

  const handleEnroll = async () => {
    if (!selectedPaymentOption || !selectedPaymentPlan || !enrollmentData) {
      setError("Please select a payment plan.");
      return;
    }

    setProcessingPayment(true);
    setError(null);
    setCardElementError('');
    
    try {
      // Validate Stripe Elements
      if (!stripe || !cardElement || !cardElementReady) {
        setCardElementError('Payment form not loaded. Please refresh and try again.');
        return;
      }

      // Create payment method using Stripe Elements
      const paymentMethod = await createStripePaymentMethodWithElements(stripe, cardElement);
      
      // Fetch payment gateway details (needed for enrollment API)
      const paymentGatewayData = await fetchPaymentGatewayDetails(instituteId, 'STRIPE', token);
      
      // Call the enrollment API with payment
      await handlePaymentForEnrollment({
        userEmail: "user@example.com", // This should come from user profile
        receiptEmail: "user@example.com", // This should come from user profile
        instituteId,
        packageSessionId,
        enrollmentData,
        paymentGatewayData,
        selectedPaymentPlan,
        selectedPaymentOption,
        amount: selectedPaymentPlan.actual_price,
        currency: selectedPaymentPlan.currency || enrollmentData.currency,
        description: `One-time payment for ${courseTitle}`,
        paymentType: 'one-time',
        paymentMethod,
        token,
      });

      // Close the main dialog
      onOpenChange(false);
      
      // Check if approval is required
      if (selectedPaymentOption.require_approval) {
        setShowPendingDialog(true);
      } else {
        setShowSuccessDialog(true);
      }
      
    } catch (err) {
      console.error('One-time payment error:', err);
      
      // Handle specific error cases
      if (err instanceof Error && err.message === 'ENROLLMENT_PENDING_APPROVAL') {
        // User already has a pending enrollment request
        onOpenChange(false);
        setShowPendingApprovalDialog(true);
      } else if (err instanceof Error) {
        const errorMsg = err.message.toLowerCase();
        if (errorMsg.includes('card') || errorMsg.includes('payment method')) {
          setCardElementError(err.message);
        } else {
          setError(err.message);
        }
      } else {
      setError("Payment processing failed. Please try again.");
      }
    } finally {
      setProcessingPayment(false);
    }
  };

  const handleExploreCourse = () => {
    setShowSuccessDialog(false);
    if (onEnrollmentSuccess) {
      onEnrollmentSuccess();
    }
  };

  if (loading) {
    return (
      <Dialog open={open} onOpenChange={onOpenChange}>
        <DialogContent className="max-w-2xl">
          <DialogHeader>
            <DialogTitle>Loading Payment Options</DialogTitle>
          </DialogHeader>
          <div className="flex items-center justify-center py-12">
            <div className="text-center">
              <Loader2 className="w-8 h-8 animate-spin mx-auto mb-4 text-primary-600" />
              <p className="text-gray-600">Loading payment options...</p>
            </div>
          </div>
        </DialogContent>
      </Dialog>
    );
  }

  if (error && !enrollmentData) {
    return (
      <Dialog open={open} onOpenChange={onOpenChange}>
        <DialogContent className="max-w-md">
          <DialogHeader>
            <DialogTitle>Payment Error</DialogTitle>
          </DialogHeader>
          <div className="text-center py-6">
            <p className="text-red-600 mb-4">{error}</p>
            <Button onClick={fetchEnrollmentData} variant="outline">
              Try Again
            </Button>
          </div>
        </DialogContent>
      </Dialog>
    );
  }

  const paymentOptions = enrollmentData ? getPaymentOptions(enrollmentData) : [];

  return (
    <>
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-2xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle className="text-xl font-bold">
            One-Time Payment for {courseTitle}
          </DialogTitle>
          {enrollmentData && (
            <p className="text-sm text-gray-600">
              Complete your one-time payment to access the course
            </p>
          )}
        </DialogHeader>

        {enrollmentData && step === 'select' && (
          <Card className="shadow-lg border bg-white w-full">
            <CardContent className="p-5 sm:p-6">
              {/* Small Subheading */}
              <div className="mb-4">
                <h3 className="text-sm font-medium text-gray-700">Choose your plan</h3>
              </div>

            {/* Course Info */}
            <Card className="bg-blue-50 border-blue-200">
              <CardHeader className="pb-3">
                <CardTitle className="text-lg text-blue-700">Course Information</CardTitle>
              </CardHeader>
              <CardContent className="space-y-2">
                <div className="flex justify-between items-center">
                  <span className="text-sm text-blue-600">Course:</span>
                  <span className="font-medium text-blue-900">{courseTitle}</span>
                </div>
                <div className="flex justify-between items-center">
                  <span className="text-sm text-blue-600">Access Period:</span>
                  <span className="text-sm text-blue-900">
                    {new Date(enrollmentData.start_date).toLocaleDateString()} - {new Date(enrollmentData.end_date).toLocaleDateString()}
                  </span>
                </div>
                {enrollmentData.learner_access_days > 0 && (
                  <div className="flex justify-between items-center">
                    <span className="text-sm text-blue-600">Access Duration:</span>
                    <span className="text-sm text-blue-900">{enrollmentData.learner_access_days} days</span>
                  </div>
                )}
              </CardContent>
            </Card>

            {/* Payment Plans */}
            <div className="space-y-4">
              {paymentOptions.length === 0 ? (
                <Card>
                  <CardContent className="py-8 text-center">
                    <p className="text-gray-600">No payment plans available at the moment.</p>
                  </CardContent>
                </Card>
              ) : (
                <div className="space-y-4">
                  {paymentOptions.map((option) => (
                    <div key={option.id} className="space-y-4">
                      <div className="grid gap-4">
                        {getPaymentPlans(option).map((plan) => (
                          <Card
                            key={plan.id}
                            className={`cursor-pointer transition-all duration-200 hover:shadow-md ${
                              selectedPaymentPlan?.id === plan.id
                                ? "ring-2 ring-blue-500 bg-blue-50"
                                : "hover:bg-gray-50"
                            }`}
                            onClick={() => {
                              setSelectedPaymentOption(option);
                              setSelectedPaymentPlan(plan);
                            }}
                          >
                            <CardContent className="p-6">
                              {/* Plan Name */}
                              <h4 className="text-xl font-bold text-gray-900 mb-2">
                                {plan.name}
                              </h4>

                              {/* Price Information */}
                              <div className="mb-3">
                                <div className="text-xl font-bold text-primary-500">
                                  {formatCurrency(plan.actual_price, plan.currency)}
                                    {plan.validity_in_days > 0 && (
                                    <span className="text-sm font-normal text-gray-500">
                                      &nbsp;/ {plan.validity_in_days} days
                                    </span>
                                    )}
                                  </div>
                                  {plan.elevated_price > plan.actual_price && (
                                    <div className="text-sm text-gray-500 line-through">
                                      {formatCurrency(plan.elevated_price, plan.currency)}
                                    </div>
                                  )}
                                </div>

                              {/* Description */}
                              {plan.description && (
                                <p className="text-sm text-gray-600 mb-3">
                                  {plan.description}
                                </p>
                              )}

                              {/* Features */}
                              {plan.feature_json && (
                                <div className="space-y-2">
                                  {(() => {
                                    try {
                                      const features = JSON.parse(plan.feature_json);
                                      return Array.isArray(features) ? features.slice(0, 4).map((feature: string, index: number) => (
                                        <div key={index} className="flex items-center space-x-2">
                                          <CheckCircle className="w-4 h-4 text-green-600 flex-shrink-0" />
                                          <span className="text-sm text-gray-700">{feature}</span>
                                        </div>
                                      )) : [];
                                    } catch {
                                      return [
                                        <div key="default" className="flex items-center space-x-2">
                                          <CheckCircle className="w-4 h-4 text-green-600 flex-shrink-0" />
                                          <span className="text-sm text-gray-700">Course access included</span>
                                        </div>
                                      ];
                                    }
                                  })()}
                              </div>
                              )}
                            </CardContent>
                          </Card>
                        ))}
                      </div>
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* Error Message */}
            {error && (
              <div className="p-4 bg-red-50 border border-red-200 rounded-lg">
                <p className="text-red-600 text-sm">{error}</p>
              </div>
            )}

            {/* Action Buttons */}
            <div className="flex justify-end space-x-3 pt-4">
              <Button
                variant="outline"
                onClick={() => onOpenChange(false)}
                disabled={processingPayment}
              >
                Cancel
              </Button>
              <MyButton
                type="button"
                scale="large"
                buttonType="primary"
                layoutVariant="default"
                disabled={!selectedPaymentOption || !selectedPaymentPlan || processingPayment}
                onClick={() => setStep('email')}
              >
                Continue to Payment
              </MyButton>
            </div>
            </CardContent>
          </Card>
        )}

        {/* Email Step */}
        {step === 'email' && selectedPaymentPlan && (
          <div className="space-y-6">
            {/* Selected Plan Summary */}
            <Card className="bg-blue-50 border-blue-200">
              <CardContent className="p-4">
                <div className="flex items-center justify-between mb-2">
                  <span className="font-semibold text-blue-700">Selected Plan</span>
                  <Button
                    variant="ghost"
                    size="sm"
                    onClick={() => setStep('select')}
                    className="text-blue-600 hover:text-blue-700"
                  >
                    Change Plan
                  </Button>
                </div>
                <div className="flex items-center justify-between text-sm mb-1">
                  <span className="text-blue-600">Plan:</span>
                  <span className="font-semibold text-blue-900">{selectedPaymentPlan.name}</span>
                </div>
                <div className="flex items-center justify-between text-sm mb-1">
                  <span className="text-blue-600">Price:</span>
                  <span className="font-semibold text-blue-900">
                    {formatCurrency(selectedPaymentPlan.actual_price, selectedPaymentPlan.currency)}
                  </span>
                </div>
                <div className="flex items-center justify-between text-sm mb-1">
                  <span className="text-blue-600">Validity:</span>
                  <span className="font-semibold text-blue-900">
                    {selectedPaymentPlan.validity_in_days} days
                  </span>
                </div>
              </CardContent>
            </Card>
            
            {/* Email Input */}
            <div className="space-y-2">
              <label className="block text-sm font-medium text-gray-700" htmlFor="one-time-email">
                Email Address
              </label>
              <div className="relative">
                <span className="absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">
                  <EnvelopeSimple size={18} />
                </span>
                <input
                  id="one-time-email"
                  type="email"
                  className={`border rounded-lg pl-10 pr-4 py-3 text-sm w-full h-12 focus:ring-2 focus:ring-blue-500 focus:border-transparent ${
                    validationError ? 'border-red-500 bg-red-50' : 'border-gray-300'
                  }`}
                  value={email}
                  onChange={(e) => {
                    setEmail(e.target.value);
                    setValidationError('');
                  }}
                  placeholder="you@example.com"
                />
              </div>
              {validationError && (
                <p className="text-red-600 text-xs">{validationError}</p>
              )}
              <p className="text-sm text-gray-500">We'll send your receipt and payment details to this email address</p>
            </div>

            {/* Navigation Buttons */}
            <div className="flex gap-3">
              <MyButton
                type="button"
                scale="large"
                buttonType="primary"
                layoutVariant="default"
                disabled={!email.trim()}
                onClick={() => {
                  // Validate email before proceeding to payment
                  if (!email || !email.trim()) {
                    setValidationError('Please enter your email address');
                    return;
                  }
                  
                  // Enhanced email validation and sanitization
                  try {
                    const sanitizedEmail = validateAndSanitizeEmail(email);
                    setEmail(sanitizedEmail);
                  } catch (error) {
                    setValidationError(error instanceof Error ? error.message : 'Please enter a valid email address');
                    return;
                  }
                  
                  setStep('payment');
                }}
              >
                Continue to Payment
              </MyButton>
              <MyButton
                type="button"
                scale="large"
                buttonType="secondary"
                layoutVariant="default"
                onClick={() => setStep('select')}
              >
                Back to Plans
              </MyButton>
            </div>
          </div>
        )}

        {/* Payment Step */}
        {step === 'payment' && selectedPaymentPlan && (
          <div className="space-y-6">
            {/* Payment Summary */}
            <Card className="bg-blue-50 border-blue-200">
              <CardHeader>
                <CardTitle className="text-blue-700">Payment Summary</CardTitle>
              </CardHeader>
              <CardContent className="space-y-3">
                <div className="flex justify-between items-center">
                  <span className="text-sm text-blue-600">Plan:</span>
                  <span className="font-medium text-blue-900">{selectedPaymentPlan.name}</span>
                </div>
                <div className="flex justify-between items-center">
                  <span className="text-sm text-blue-600">Amount:</span>
                  <span className="font-bold text-lg text-blue-600">
                    {formatCurrency(selectedPaymentPlan.actual_price, selectedPaymentPlan.currency)}
                  </span>
                </div>
              </CardContent>
            </Card>

            {/* Payment Form */}
            <Card>
              <CardHeader>
                <CardTitle>Payment Details</CardTitle>
              </CardHeader>
              <CardContent className="space-y-4">
                <div>
                  <label className="block text-sm font-medium text-gray-700 mb-2">
                    Card Details
                  </label>
                  <div className={`border rounded-lg p-3 min-h-[48px] ${
                    cardElementError ? 'border-red-500 bg-red-50' : 'border-gray-300'
                  }`}>
                    {!cardElementReady && (
                      <div className="flex items-center justify-center h-full text-gray-500">
                        <Loader2 className="w-4 h-4 animate-spin mr-2" />
                        Loading payment form...
                </div>
                    )}
                    <div ref={cardElementRef} className="w-full h-full" />
                  </div>
                  
                  {cardElementError && (
                    <div className="text-red-600 text-sm mt-2">
                      {cardElementError}
                  </div>
                  )}
                </div>

                <div className="flex items-center justify-center space-x-3 pt-4">
                  <MyButton
                    type="button"
                    scale="large"
                    buttonType="primary"
                    layoutVariant="default"
                    disabled={processingPayment}
                    onClick={handleEnroll}
                    className="flex items-center space-x-2"
                  >
                    {processingPayment ? (
                      <>
                        <Loader2 className="w-4 h-4 animate-spin" />
                        Processing...
                      </>
                    ) : (
                      <>
                        <Lock className="w-4 h-4" />
                        Pay Now
                      </>
                    )}
                  </MyButton>
                </div>

                <div className="text-center text-xs text-gray-500 flex items-center justify-center space-x-1">
                  <Lock className="w-3 h-3" />
                  Secure payment powered by
                  <span className="font-semibold flex items-center space-x-1 ml-1">
                    <SiStripe className="w-4 h-4 text-indigo-600" />
                    Stripe
                  </span>
                </div>
              </CardContent>
            </Card>
          </div>
        )}
      </DialogContent>
    </Dialog>

      {/* Success Dialog */}
      <EnrollmentSuccessDialog
        open={showSuccessDialog}
        onOpenChange={setShowSuccessDialog}
        courseTitle={courseTitle}
        onExploreCourse={handleExploreCourse}
      />

      {/* Pending Dialog */}
      <EnrollmentPendingDialog
        open={showPendingDialog}
        onOpenChange={setShowPendingDialog}
        courseTitle={courseTitle}
      />

      {/* Pending Approval Dialog */}
      <EnrollmentPendingApprovalDialog
        open={showPendingApprovalDialog}
        onOpenChange={setShowPendingApprovalDialog}
        courseTitle={courseTitle}
        onClose={() => setShowPendingApprovalDialog(false)}
      />
    </>
  );
}; 