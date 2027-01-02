import React, { useState } from 'react';
import { MOCK_FEE_TYPES } from './FeeTypesTab';
import { StatusPill } from '@/components/design-system/status-chips';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';

const MOCK_PLANS = {
    'Tuition Fee': [
        { id: 'p1', name: 'Annual', installments: 1, split: '100%', isDefault: false },
        { id: 'p2', name: 'Term-wise', installments: 3, split: '33% each', isDefault: false },
        { id: 'p3', name: 'Quarterly', installments: 4, split: '25% each', isDefault: true },
        { id: 'p4', name: 'Monthly', installments: 12, split: '8.33% each', isDefault: false },
    ],
    'Bus Fee': [
        { id: 'p5', name: 'Annual', installments: 1, split: '100%', isDefault: true },
        { id: 'p6', name: 'Term-wise', installments: 3, split: '33% each', isDefault: false },
    ],
    'Hostel Fee': [
        { id: 'p7', name: 'Quarterly', installments: 4, split: '25% each', isDefault: false },
        { id: 'p8', name: 'Monthly', installments: 12, split: '8.33% each', isDefault: true },
    ]
};

export default function InstallmentPlansTab() {
    const [selectedType, setSelectedType] = useState('Tuition Fee');
    const [isAddPlanOpen, setAddPlanOpen] = useState(false);
    const [splitType, setSplitType] = useState<'Equal' | 'Custom'>('Equal');
    const [installments, setInstallments] = useState(4);

    const currentPlans = MOCK_PLANS[selectedType as keyof typeof MOCK_PLANS] || [];

    return (
        <div className="flex flex-col gap-6 animate-in fade-in duration-300">
            {/* Toolbar */}
            <div className="flex items-center justify-between bg-gray-50 border border-gray-100 p-4 rounded-lg">
                <div className="flex items-center gap-4">
                    <span className="text-sm font-medium text-gray-700 whitespace-nowrap">Select Fee Type:</span>
                    <select
                        value={selectedType}
                        onChange={(e) => setSelectedType(e.target.value)}
                        className="rounded-md border-gray-300 py-1.5 px-3 w-64 text-sm focus:ring-primary-300 focus:border-primary-300 outline-none font-medium"
                    >
                        {MOCK_FEE_TYPES.map(f => (
                            <option key={f.id} value={f.name}>{f.name}</option>
                        ))}
                    </select>
                </div>
                <button
                    onClick={() => setAddPlanOpen(true)}
                    className="flex items-center gap-2 bg-primary-500 text-primary-foreground px-4 py-2 rounded-md text-sm font-medium hover:bg-primary-solid-hover transition"
                >
                    <svg className="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M12 4v16m8-8H4"></path></svg>
                    Add Installment Plan
                </button>
            </div>

            {/* Plans Table */}
            <div className="overflow-hidden rounded-xl border border-neutral-200">
                <Table>
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead>Plan Name</TableHead>
                            <TableHead>Installments</TableHead>
                            <TableHead>Split</TableHead>
                            <TableHead className="text-center">Default</TableHead>
                            <TableHead className="text-end">Actions</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {currentPlans.length > 0 ? currentPlans.map((plan) => (
                            <TableRow key={plan.id}>
                                <TableCell className="font-medium text-neutral-900">{plan.name}</TableCell>
                                <TableCell className="text-neutral-600">{plan.installments} payment{plan.installments > 1 ? 's' : ''}</TableCell>
                                <TableCell className="text-neutral-600">{plan.split}</TableCell>
                                <TableCell className="text-center">
                                    {plan.isDefault && (
                                        <StatusPill dot={false} className="mx-auto">
                                            Default
                                        </StatusPill>
                                    )}
                                </TableCell>
                                <TableCell className="space-x-3 text-end rtl:space-x-reverse">
                                    <button className="text-primary-600 hover:text-primary-700 font-medium">Edit</button>
                                    <button className="text-red-500 hover:text-red-700 font-medium">Delete</button>
                                </TableCell>
                            </TableRow>
                        )) : (
                            <TableRow>
                                <TableCell colSpan={5} className="text-center py-8 text-neutral-600">
                                    No installment plans configured for this fee type.
                                </TableCell>
                            </TableRow>
                        )}
                    </TableBody>
                </Table>
            </div>

            {/* Add Installment Plan Modal Simulation */}
            {isAddPlanOpen && (
                <div className="fixed inset-0 z-50 flex items-center justify-center bg-neutral-900/50 animate-in fade-in duration-200">
                    <div className="bg-white rounded-xl shadow-xl w-full max-w-lg overflow-hidden flex flex-col mx-4">

                        <div className="flex items-center justify-between border-b px-6 py-4 bg-gray-50/50">
                            <h3 className="text-title text-neutral-900">
                                Add Installment Plan - {selectedType}
                            </h3>
                            <button onClick={() => setAddPlanOpen(false)} className="text-gray-400 hover:text-gray-600 p-1">
                                <svg className="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M6 18L18 6M6 6l12 12"></path></svg>
                            </button>
                        </div>

                        <div className="p-6 space-y-5">
                            <div>
                                <label className="block mb-1 text-body font-medium text-neutral-800">Plan Name<span className="ms-0.5 text-danger-600">*</span></label>
                                <input type="text" placeholder="E.g., Quarterly, Half-yearly, Custom" className="w-full border border-gray-300 rounded-md px-3 py-2 text-sm focus:ring-primary-300 focus:border-primary-300 outline-none" />
                            </div>

                            <div>
                                <label className="block mb-1 text-body font-medium text-neutral-800">Number of Installments<span className="ms-0.5 text-danger-600">*</span></label>
                                <input aria-label="Number of Installments"
                                    type="number"
                                    min="1"
                                    max="12"
                                    value={installments}
                                    onChange={(e) => setInstallments(Number(e.target.value))}
                                    className="w-full border border-gray-300 rounded-md px-3 py-2 text-sm focus:ring-primary-300 focus:border-primary-300 outline-none"
                                />
                            </div>

                            <div>
                                <label className="block text-sm font-medium text-gray-700 mb-2">Split Type</label>
                                <div className="flex gap-4 p-3 border border-gray-200 rounded-md bg-gray-50/50">
                                    <label className="flex items-center gap-2 cursor-pointer">
                                        <input
                                            type="radio"
                                            name="splitType"
                                            checked={splitType === 'Equal'}
                                            onChange={() => setSplitType('Equal')}
                                            className="text-primary-600 focus:ring-primary-300"
                                        />
                                        <span className="text-sm font-medium text-gray-700">Equal Split</span>
                                    </label>
                                    <label className="flex items-center gap-2 cursor-pointer">
                                        <input
                                            type="radio"
                                            name="splitType"
                                            checked={splitType === 'Custom'}
                                            onChange={() => setSplitType('Custom')}
                                            className="text-primary-600 focus:ring-primary-300"
                                        />
                                        <span className="text-sm font-medium text-gray-700">Custom Split (%)</span>
                                    </label>
                                </div>
                            </div>

                            {splitType === 'Custom' && installments > 0 && (
                                <div className="bg-gray-50 border border-gray-200 rounded-md p-4 space-y-3">
                                    {Array.from({length: installments}).map((_, i) => (
                                        <div key={i} className="flex justify-between items-center text-sm">
                                            <span className="text-gray-600 font-medium">Installment {i + 1}:</span>
                                            <div className="flex items-center border border-gray-300 rounded overflow-hidden bg-white">
                                                <input type="number" defaultValue={Math.floor(100/installments)} className="w-16 px-2 py-1 outline-none text-right" />
                                                <span className="bg-gray-100 text-gray-500 px-2 py-1 border-l">%</span>
                                            </div>
                                        </div>
                                    ))}
                                    <div className="flex justify-between font-semibold border-t border-gray-200 pt-3 mt-3 text-sm">
                                        <span>Total:</span>
                                        <span className="text-green-600 flex items-center gap-1">100% <svg className="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24"><path strokeLinecap="round" strokeLinejoin="round" strokeWidth="2" d="M5 13l4 4L19 7"></path></svg></span>
                                    </div>
                                </div>
                            )}

                            <div className="flex justify-between items-center pt-2">
                                <span className="text-sm font-semibold text-gray-700">Set as Default Plan:</span>
                                <label className="flex items-center gap-2 cursor-pointer border p-2 rounded-md hover:bg-gray-50">
                                    <input type="checkbox" className="w-5 h-5 rounded border-gray-300 text-primary-600 focus:ring-primary-300" defaultChecked />
                                    <span className="text-sm font-medium text-gray-700">Yes</span>
                                </label>
                            </div>
                        </div>

                        <div className="border-t border-gray-200 px-6 py-4 bg-gray-50 flex justify-end gap-3">
                            <button onClick={() => setAddPlanOpen(false)} className="px-4 py-2 border border-gray-300 bg-white rounded-md text-sm font-medium text-gray-700 hover:bg-gray-50">Cancel</button>
                            <button onClick={() => setAddPlanOpen(false)} className="px-4 py-2 bg-primary-500 rounded-md text-sm font-medium text-primary-foreground hover:bg-primary-solid-hover shadow-sm">Save Plan</button>
                        </div>
                    </div>
                </div>
            )}
        </div>
    );
}
