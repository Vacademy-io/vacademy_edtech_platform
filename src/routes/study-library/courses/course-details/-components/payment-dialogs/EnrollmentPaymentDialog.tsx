import React, { useState, useEffect } from "react";

import { Button } from "@/components/ui/button";
import { Loader2 } from "lucide-react";
import {
  fetchEnrollmentDetails,
  type EnrollmentResponse,
} from "../../-services/enrollment-api";
import { DonationDialog } from "@/components/common/donation/DonationDialog";
import { SubscriptionPaymentDialog } from "./SubscriptionPaymentDialog";
import { OneTimePaymentDialog } from "./OneTimePaymentDialog";
import { FreePlanDialog } from "./FreePlanDialog";

interface EnrollmentPaymentRouterProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  packageSessionId: string;
  instituteId: string;
  token: string;
  courseTitle?: string;
  inviteCode?: string;
  onEnrollmentSuccess?: () => void;
}

export const EnrollmentPaymentDialog: React.FC<EnrollmentPaymentRouterProps> = ({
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

  const [paymentType, setPaymentType] = useState<string | null>(null);

  // Fetch enrollment data when dialog opens
  useEffect(() => {
    if (open && packageSessionId) {
      fetchEnrollmentData();
    }
  }, [open, packageSessionId]);

  const fetchEnrollmentData = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await fetchEnrollmentDetails(inviteCode, instituteId, packageSessionId, token);
      setEnrollmentData(data);
      
      // Determine payment type from the first payment option
      if (data.package_session_to_payment_options && data.package_session_to_payment_options.length > 0) {
        console.log('EnrollmentPaymentDialog - All payment options:', data.package_session_to_payment_options);
        const firstPaymentOption = data.package_session_to_payment_options[0].payment_option;
        console.log('EnrollmentPaymentDialog - First payment option:', firstPaymentOption);
        console.log('EnrollmentPaymentDialog - Payment type:', firstPaymentOption.type);
        setPaymentType(firstPaymentOption.type);
      }
    } catch (err) {
      setError("Failed to load enrollment options. Please try again.");
    } finally {
      setLoading(false);
    }
  };

  if (loading) {
    return (
      <div className="fixed inset-0 z-[9999] bg-black/60 animate-fade-in flex items-center justify-center">
        <div className="bg-white rounded-lg p-6 max-w-sm">
          <div className="text-center">
            <Loader2 className="w-8 h-8 animate-spin mx-auto mb-4 text-primary-600" />
            <p className="text-gray-600">Loading enrollment options...</p>
          </div>
        </div>
      </div>
    );
  }

  if (error && !enrollmentData) {
    return (
      <div className="fixed inset-0 z-[9999] bg-black/60 animate-fade-in flex items-center justify-center">
        <div className="bg-white rounded-lg p-6 max-w-sm">
          <div className="text-center">
            <h3 className="text-lg font-semibold mb-4">Enrollment Error</h3>
            <p className="text-red-600 mb-4">{error}</p>
            <Button onClick={fetchEnrollmentData} variant="outline">
              Try Again
            </Button>
          </div>
        </div>
      </div>
    );
  }



  // Function to render the appropriate dialog based on payment type
  const renderPaymentDialog = () => {
    if (!paymentType) return null;

    const commonProps = {
      packageSessionId,
      instituteId,
      token,
      courseTitle,
      inviteCode,
      onEnrollmentSuccess,
    };

    switch (paymentType.toLowerCase()) {
      case 'donation':
        return (
          <DonationDialog
            open={open}
            onOpenChange={onOpenChange}
            courseTitle={courseTitle}
            packageSessionId={packageSessionId}
            instituteId={instituteId}
            token={token}
            inviteCode={inviteCode}
            onContinue={() => onOpenChange(false)}
            onSkip={() => onOpenChange(false)}
          />
        );
      
      case 'subscription':
        return (
          <SubscriptionPaymentDialog
            open={open}
            onOpenChange={onOpenChange}
            {...commonProps}
          />
        );
      
      case 'one-time':
      case 'one_time':
      case 'onetime':
        return (
          <OneTimePaymentDialog
            open={open}
            onOpenChange={onOpenChange}
            {...commonProps}
          />
        );
      
      case 'free':
      case 'free_plan':
        return (
          <FreePlanDialog
            open={open}
            onOpenChange={onOpenChange}
            {...commonProps}
          />
        );
      
      default:
        // Fallback to subscription dialog for unknown types
        return (
          <SubscriptionPaymentDialog
            open={open}
            onOpenChange={onOpenChange}
            {...commonProps}
          />
        );
    }
  };



  // Show error state
  if (error) {
    return (
      <div className="fixed inset-0 z-[9999] bg-black/60 animate-fade-in flex items-center justify-center">
        <div className="bg-white rounded-lg p-6 max-w-sm">
          <div className="text-center">
            <h3 className="text-lg font-semibold mb-4">Enrollment Error</h3>
            <p className="text-red-600 mb-4">{error}</p>
            <Button onClick={fetchEnrollmentData} variant="outline">
              Try Again
            </Button>
          </div>
        </div>
      </div>
    );
  }

  // Render the appropriate payment dialog based on type
  return renderPaymentDialog();
}; 