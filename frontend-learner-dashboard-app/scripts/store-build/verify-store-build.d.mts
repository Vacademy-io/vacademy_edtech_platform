export interface StoreCheckResult {
    errors: string[];
    warnings: string[];
}
export declare function readFlavorConfig(appRoot: string): Record<string, { appName: string }>;
export declare function verifyWebDir(o: { dir: string; appId: string; flavorConfig: Record<string, { appName: string }> }): StoreCheckResult;
export declare function verifyIosApp(o: { app: string; appId: string }): StoreCheckResult;
export declare function report(result: StoreCheckResult, label: string): void;
