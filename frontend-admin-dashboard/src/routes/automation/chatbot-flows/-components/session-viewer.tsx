import { useEffect, useState, useCallback } from 'react';
import { ChatCircle, User, Robot } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import {
    listFlowSessions,
    getSessionDetail,
    getFlowAnalytics,
    ChatbotFlowSession,
    FlowAnalytics,
} from '../-services/chatbot-flow-api';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { PageHeader } from '@/components/design-system/page-header';
import { formatDateTime } from '@/lib/formatters';

interface SessionViewerProps {
    flowId: string;
    flowName: string;
    onBack: () => void;
}

export function SessionViewer({ flowId, flowName, onBack }: SessionViewerProps) {
    const { t, i18n } = useTranslation('automationSessionViewer');
    const [sessions, setSessions] = useState<ChatbotFlowSession[]>([]);
    const [selectedSession, setSelectedSession] = useState<ChatbotFlowSession | null>(null);
    const [analytics, setAnalytics] = useState<FlowAnalytics | null>(null);
    const [statusFilter, setStatusFilter] = useState<string>('');
    const [loading, setLoading] = useState(true);

    const loadData = useCallback(async () => {
        setLoading(true);
        try {
            const [sessionsData, analyticsData] = await Promise.all([
                listFlowSessions(flowId, statusFilter || undefined),
                getFlowAnalytics(flowId),
            ]);
            setSessions(sessionsData);
            setAnalytics(analyticsData);
        } catch (err) {
            console.error('Failed to load session data', err);
        } finally {
            setLoading(false);
        }
    }, [flowId, statusFilter]);

    useEffect(() => {
        loadData();
    }, [loadData]);

    const handleSelectSession = async (sessionId: string) => {
        try {
            const detail = await getSessionDetail(sessionId);
            setSelectedSession(detail);
        } catch (err) {
            console.error('Failed to load session detail', err);
        }
    };

    const statusColor = (status: string) => {
        switch (status) {
            case 'ACTIVE': return 'bg-green-100 text-green-700';
            case 'COMPLETED': return 'bg-info-50 text-info-700';
            case 'ERROR': return 'bg-red-100 text-red-700';
            case 'TIMED_OUT': return 'bg-yellow-100 text-yellow-700';
            default: return 'bg-gray-100 text-gray-600';
        }
    };

    return (
        <div className="flex flex-col h-full">
            {/* Header */}
            <PageHeader title={flowName} description={t('sessionsAndAnalytics')} onBack={onBack} actions={<><select
                        value={statusFilter}
                        onChange={(e) => setStatusFilter(e.target.value)}
                        className="text-xs border rounded px-2 py-1"
                    >
                        <option value="">{t('statusFilter.all')}</option>
                        <option value="ACTIVE">{t('statusFilter.active')}</option>
                        <option value="COMPLETED">{t('statusFilter.completed')}</option>
                        <option value="ERROR">{t('statusFilter.error')}</option>
                        <option value="TIMED_OUT">{t('statusFilter.timedOut')}</option>
                    </select>
                    <button onClick={loadData} className="text-xs px-3 py-1 bg-gray-100 rounded hover:bg-gray-200">
                        {t('refresh')}
                    </button></>} />

            {/* Analytics summary */}
            {analytics && (
                <StatStrip
                    columns={5}
                    compact
                    joined
                    className="shrink-0 border-b border-neutral-200"
                >
                    <Stat label={t('stats.total')} value={analytics.totalSessions} />
                    <Stat label={t('stats.active')} value={analytics.activeSessions} />
                    <Stat label={t('stats.completed')} value={analytics.completedSessions} />
                    <Stat label={t('stats.errors')} value={analytics.errorSessions} tone="danger" />
                    <Stat
                        label={t('stats.timedOut')}
                        value={analytics.timedOutSessions}
                        tone="warning"
                    />
                </StatStrip>
            )}

            {/* Content: session list + chat detail */}
            <div className="flex flex-1 overflow-hidden">
                {/* Session list */}
                <div className="w-80 border-r overflow-y-auto bg-white">
                    {loading ? (
                        <p className="p-4 text-sm text-neutral-500">{t('loadingSessions')}</p>
                    ) : sessions.length === 0 ? (
                        <p className="p-4 text-sm text-neutral-500">{t('noSessionsFound')}</p>
                    ) : (
                        sessions.map((s) => (
                            <button
                                key={s.id}
                                onClick={() => handleSelectSession(s.id)}
                                className={`w-full text-left px-4 py-3 border-b hover:bg-gray-50 transition ${
                                    selectedSession?.id === s.id ? 'bg-primary-50' : ''
                                }`}
                            >
                                <div className="flex justify-between items-center">
                                    <span className="text-sm font-medium text-gray-800 truncate">
                                        {s.userPhone}
                                    </span>
                                    <span className={`text-caption font-medium px-2 py-0.5 rounded-full ${statusColor(s.status)}`}>
                                        {s.status}
                                    </span>
                                </div>
                                <div className="flex justify-between items-center mt-1">
                                    <span className="text-xs text-gray-500 truncate">
                                        {s.currentNodeName || s.currentNodeType || '—'}
                                    </span>
                                    <span className="text-xs text-neutral-500">
                                        {s.lastActivityAt ? formatTime(s.lastActivityAt, i18n.language) : '—'}
                                    </span>
                                </div>
                            </button>
                        ))
                    )}
                </div>

                {/* Chat detail */}
                <div className="flex-1 flex flex-col bg-gray-100">
                    {selectedSession ? (
                        <>
                            {/* Session info bar */}
                            <div className="px-4 py-2 bg-white border-b flex items-center justify-between">
                                <div>
                                    <span className="text-sm font-medium">{selectedSession.userPhone}</span>
                                    {selectedSession.userId && (
                                        <span className="text-xs text-neutral-500 ms-2">
                                            {t('userId', { id: selectedSession.userId })}
                                        </span>
                                    )}
                                </div>
                                <div className="flex items-center gap-2 text-xs text-gray-500">
                                    <span>
                                        {t('nodeLabel')}{' '}
                                        <strong>{selectedSession.currentNodeName || '—'}</strong>
                                    </span>
                                    <span className={`px-1.5 py-0.5 rounded-full ${statusColor(selectedSession.status)}`}>
                                        {selectedSession.status}
                                    </span>
                                </div>
                            </div>

                            {/* Messages */}
                            <div className="flex-1 overflow-y-auto p-4 space-y-3">
                                {selectedSession.messages && selectedSession.messages.length > 0 ? (
                                    selectedSession.messages.map((msg, i) => (
                                        <div
                                            key={msg.id || i}
                                            className={`flex ${msg.direction === 'OUTGOING' ? 'justify-end' : 'justify-start'}`}
                                        >
                                            <div
                                                className={`max-w-xs px-3 py-2 rounded-lg text-sm ${
                                                    msg.direction === 'OUTGOING'
                                                        ? 'bg-primary-500 text-primary-foreground rounded-br-none'
                                                        : 'bg-white text-gray-800 rounded-bl-none border'
                                                }`}
                                            >
                                                <div className="flex items-center gap-1 mb-1">
                                                    {msg.direction === 'OUTGOING' ? (
                                                        <Robot size={12} />
                                                    ) : (
                                                        <User size={12} />
                                                    )}
                                                    <span className="text-xs opacity-70">
                                                        {msg.direction === 'OUTGOING' ? t('bot') : t('user')}
                                                    </span>
                                                </div>
                                                <p className="whitespace-pre-wrap break-words">{msg.body}</p>
                                                <p className={`text-xs mt-1 ${msg.direction === 'OUTGOING' ? 'text-primary-700' : 'text-neutral-500'}`}>
                                                    {msg.timestamp ? formatTime(msg.timestamp, i18n.language) : ''}
                                                    {msg.source ? ` · ${msg.source}` : ''}
                                                </p>
                                            </div>
                                        </div>
                                    ))
                                ) : (
                                    <p className="text-center text-sm text-neutral-500 py-8">
                                        {t('noMessages')}
                                    </p>
                                )}
                            </div>
                        </>
                    ) : (
                        <div className="flex-1 flex items-center justify-center">
                            <div className="text-center text-neutral-500">
                                <ChatCircle size={48} className="mx-auto mb-2 opacity-50" />
                                <p className="text-sm">{t('selectSessionPrompt')}</p>
                            </div>
                        </div>
                    )}
                </div>
            </div>
        </div>
    );
}

function formatTime(timestamp: string, lang: string): string {
    try {
        const d = new Date(timestamp);
        return formatDateTime(d, { year: undefined });
    } catch {
        return timestamp;
    }
}
